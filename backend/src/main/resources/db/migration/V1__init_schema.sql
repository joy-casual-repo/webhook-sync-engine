-- All DATETIME columns are UTC. The JDBC URL pins the session time zone to UTC.

CREATE TABLE tenants (
    id                      BIGINT       NOT NULL AUTO_INCREMENT,
    slug                    VARCHAR(64)  NOT NULL,
    name                    VARCHAR(120) NOT NULL,
    active                  BOOLEAN      NOT NULL DEFAULT TRUE,
    -- NULL means "use the application default"
    rate_limit_capacity     INT          NULL,
    rate_limit_per_second   INT          NULL,
    created_at              DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),

    PRIMARY KEY (id),
    CONSTRAINT uk_tenants_slug UNIQUE (slug),
    CONSTRAINT ck_tenants_rate_capacity CHECK (rate_limit_capacity > 0),
    CONSTRAINT ck_tenants_rate_per_second CHECK (rate_limit_per_second > 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;


CREATE TABLE subscriptions (
    id              BIGINT        NOT NULL AUTO_INCREMENT,
    tenant_id       BIGINT        NOT NULL,
    name            VARCHAR(120)  NOT NULL,
    -- Binary collation: 'order.created' and 'Order.Created' are different types
    event_type      VARCHAR(100)  CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    target_url      VARCHAR(2048) NOT NULL,
    -- Needed in the clear to compute HMACs, so it cannot be hashed.
    -- Encrypt at rest before any real deployment.
    signing_secret  VARCHAR(255)  NOT NULL,
    active          BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at      DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at      DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
                                  ON UPDATE CURRENT_TIMESTAMP(6),

    PRIMARY KEY (id),
    CONSTRAINT uk_subscriptions_tenant_name UNIQUE (tenant_id, name),
    CONSTRAINT fk_subscriptions_tenant FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    -- Fan-out lookup at ingestion
    INDEX idx_subscriptions_fanout (tenant_id, event_type, active)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;


-- One row per (event, subscriber): each subscriber retries and fails independently.
CREATE TABLE outbox_events (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    -- Shared by every row fanned out from one POST and unchanged by retries and
    -- replays. Sent as X-Event-Id so receivers can deduplicate.
    event_id          CHAR(36)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tenant_id         BIGINT       NOT NULL,
    subscription_id   BIGINT       NOT NULL,
    -- Binary collation: under the default one, keys 'abc' and 'ABC' would collide
    idempotency_key   VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    -- SHA-256 of the request, to reject a key reused with a different body
    request_hash      CHAR(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    event_type        VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    -- Text, not JSON: the JSON type reorders keys and can lose numeric precision,
    -- and a relay must deliver the payload it was given.
    payload           MEDIUMTEXT   NOT NULL,

    status            VARCHAR(20)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING',
    -- Attempts in the current run; reset to 0 by a DLQ replay
    attempt_count     INT          NOT NULL DEFAULT 0,
    replay_count      INT          NOT NULL DEFAULT 0,

    -- Set only while claimable (PENDING, RETRY_WAIT), otherwise NULL
    next_attempt_at   DATETIME(6)  NULL DEFAULT CURRENT_TIMESTAMP(6),
    -- Set only while IN_PROGRESS. locked_by is '<instance>:<claim uuid>', unique per
    -- claim, so a worker that lost its lease cannot overwrite the new owner's result.
    locked_by         VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
    lease_until       DATETIME(6)  NULL,
    -- Set only once DELIVERED or DEAD_LETTER
    completed_at      DATETIME(6)  NULL,

    last_status_code  SMALLINT     NULL,
    last_error        VARCHAR(500) NULL,
    created_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
                                   ON UPDATE CURRENT_TIMESTAMP(6),

    PRIMARY KEY (id),
    CONSTRAINT uk_outbox_idempotency UNIQUE (tenant_id, idempotency_key, subscription_id),
    CONSTRAINT fk_outbox_tenant FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    CONSTRAINT fk_outbox_subscription FOREIGN KEY (subscription_id) REFERENCES subscriptions (id),

    -- Makes an inconsistent state impossible to store, whatever the Java code does
    CONSTRAINT ck_outbox_state CHECK (
        (status IN ('PENDING', 'RETRY_WAIT')
            AND next_attempt_at IS NOT NULL AND locked_by IS NULL
            AND lease_until IS NULL AND completed_at IS NULL)
        OR (status = 'IN_PROGRESS'
            AND next_attempt_at IS NULL AND locked_by IS NOT NULL
            AND lease_until IS NOT NULL AND completed_at IS NULL)
        OR (status IN ('DELIVERED', 'DEAD_LETTER')
            AND next_attempt_at IS NULL AND locked_by IS NULL
            AND lease_until IS NULL AND completed_at IS NOT NULL)
    ),

    -- Claim query. Deliberately not led by status: status IN (...) ORDER BY
    -- next_attempt_at needs a filesort, and InnoDB then locks every matching row
    -- rather than the 50 returned. Here the scan stops at LIMIT.
    INDEX idx_outbox_due (next_attempt_at, id),
    -- Reaper: expired leases
    INDEX idx_outbox_lease (lease_until),
    -- DLQ listing, delivered-over-time chart, counts per status
    INDEX idx_outbox_status_completed (status, completed_at),
    -- Ingested-over-time chart
    INDEX idx_outbox_created (created_at),
    -- Look up all deliveries of one event
    INDEX idx_outbox_event (event_id),
    -- Per-subscription delivery feed
    INDEX idx_outbox_subscription (subscription_id, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;


-- Append-only audit log: the application only ever INSERTs here.
CREATE TABLE delivery_attempts (
    id                BIGINT        NOT NULL AUTO_INCREMENT,
    outbox_event_id   BIGINT        NOT NULL,
    -- 0 for the original run, 1 for the first replay, and so on
    replay_number     INT           NOT NULL DEFAULT 0,
    attempt_number    INT           NOT NULL,
    outcome           VARCHAR(20)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    -- NULL when no HTTP response arrived (timeout, connection error, lost lease)
    status_code       SMALLINT      NULL,
    error_message     VARCHAR(500)  NULL,
    response_snippet  VARCHAR(1000) NULL,
    duration_ms       INT           NULL,
    worker_id         VARCHAR(128)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    attempted_at      DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),

    PRIMARY KEY (id),
    -- Also serves the attempt-history drawer, already in display order
    CONSTRAINT uk_attempts_sequence UNIQUE (outbox_event_id, replay_number, attempt_number),
    -- Retries-over-time chart
    INDEX idx_attempts_time (attempted_at, outcome),
    CONSTRAINT fk_attempts_outbox FOREIGN KEY (outbox_event_id) REFERENCES outbox_events (id),
    CONSTRAINT ck_attempts_outcome CHECK (
        outcome IN ('SUCCESS', 'RETRYABLE_FAILURE', 'PERMANENT_FAILURE', 'LEASE_EXPIRED')
    )
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
