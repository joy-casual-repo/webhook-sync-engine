package com.portfolio.webhook.dispatch;

import com.portfolio.webhook.config.WebhookProperties;
import com.portfolio.webhook.domain.AttemptOutcome;
import com.portfolio.webhook.domain.DeliveryStatus;
import com.portfolio.webhook.resilience.RetryPolicy;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every state change of a leased outbox row. All times come from the database clock, so instances
 * with skewed clocks still agree on when a lease expires.
 */
@Repository
public class OutboxRepository {

    private static final int REAP_BATCH = 100;

    private record ExpiredLease(long id, String claimToken, int attemptCount, int replayCount) {}

    private final JdbcClient jdbc;
    private final RetryPolicy retryPolicy;
    private final Duration leaseDuration;
    private final String instanceId = ProcessHandle.current().pid() + "-" + UUID.randomUUID().toString().substring(0, 8);

    OutboxRepository(JdbcClient jdbc, RetryPolicy retryPolicy, WebhookProperties properties) {
        this.jdbc = jdbc;
        this.retryPolicy = retryPolicy;
        this.leaseDuration = properties.dispatcher().leaseDuration();
    }

    /**
     * Leases up to {@code limit} due rows. SKIP LOCKED makes concurrent dispatchers pick different
     * rows instead of queueing. The row locks end at commit; from then on the lease protects them.
     */
    @Transactional
    public List<ClaimedDelivery> claimDue(int limit) {
        // No status filter: next_attempt_at is non-NULL only for claimable rows (ck_outbox_state),
        // and filtering on status would make InnoDB lock far more than `limit` rows.
        List<Long> ids = jdbc.sql("""
                        SELECT id FROM outbox_events
                        WHERE next_attempt_at <= UTC_TIMESTAMP(6)
                        ORDER BY next_attempt_at, id
                        LIMIT :limit
                        FOR UPDATE SKIP LOCKED
                        """)
                .param("limit", limit)
                .query(Long.class)
                .list();
        if (ids.isEmpty()) {
            return List.of();
        }

        String claimToken = instanceId + ":" + UUID.randomUUID();
        jdbc.sql("""
                        UPDATE outbox_events
                        SET status = 'IN_PROGRESS', next_attempt_at = NULL, locked_by = :token,
                            lease_until = UTC_TIMESTAMP(6) + INTERVAL :leaseMicros MICROSECOND
                        WHERE id IN (:ids)
                        """)
                .param("token", claimToken)
                .param("leaseMicros", micros(leaseDuration))
                .param("ids", ids)
                .update();

        return jdbc.sql("""
                        SELECT o.id, o.event_id, o.event_type, o.payload, o.attempt_count, o.replay_count,
                               o.tenant_id, t.rate_limit_capacity, t.rate_limit_per_second,
                               o.subscription_id, s.target_url, s.signing_secret
                        FROM outbox_events o
                        JOIN tenants t ON t.id = o.tenant_id
                        JOIN subscriptions s ON s.id = o.subscription_id
                        WHERE o.id IN (:ids)
                        """)
                .param("ids", ids)
                .query((rs, n) -> new ClaimedDelivery(
                        rs.getLong("id"), claimToken, rs.getString("event_id"), rs.getString("event_type"),
                        rs.getString("payload"), rs.getInt("attempt_count"), rs.getInt("replay_count"),
                        rs.getLong("tenant_id"),
                        rs.getObject("rate_limit_capacity", Integer.class),
                        rs.getObject("rate_limit_per_second", Integer.class),
                        rs.getLong("subscription_id"), rs.getString("target_url"), rs.getString("signing_secret")))
                .list();
    }

    /** Hands a row back unsent (circuit open or rate limited). Does not use up an attempt. */
    @Transactional
    public boolean defer(ClaimedDelivery delivery, Duration delay) {
        return jdbc.sql("""
                        UPDATE outbox_events
                        SET status = 'RETRY_WAIT', locked_by = NULL, lease_until = NULL,
                            next_attempt_at = UTC_TIMESTAMP(6) + INTERVAL :delayMicros MICROSECOND
                        WHERE id = :id AND status = 'IN_PROGRESS' AND locked_by = :token
                        """)
                .param("delayMicros", micros(delay))
                .param("id", delivery.id())
                .param("token", delivery.claimToken())
                .update() == 1;
    }

    /**
     * Stores the attempt and the row's next state together.
     *
     * @return false if the lease had already been lost, in which case nothing is written
     */
    @Transactional
    public boolean complete(ClaimedDelivery delivery, AttemptResult result) {
        return finishAttempt(
                delivery.id(), delivery.claimToken(), delivery.attemptCount() + 1, delivery.replayCount(), result);
    }

    /**
     * Recovers rows whose worker crashed or stalled. A lost lease counts as an attempt: otherwise an
     * event that crashes its worker would be retried forever.
     */
    @Transactional
    public int reapExpiredLeases() {
        List<ExpiredLease> expired = jdbc.sql("""
                        SELECT id, locked_by, attempt_count, replay_count FROM outbox_events
                        WHERE lease_until < UTC_TIMESTAMP(6)
                        ORDER BY lease_until
                        LIMIT :limit
                        FOR UPDATE SKIP LOCKED
                        """)
                .param("limit", REAP_BATCH)
                .query((rs, n) -> new ExpiredLease(
                        rs.getLong("id"), rs.getString("locked_by"),
                        rs.getInt("attempt_count"), rs.getInt("replay_count")))
                .list();
        AttemptResult lost = new AttemptResult(
                AttemptOutcome.LEASE_EXPIRED, null, "Worker lease expired before a result was recorded",
                null, null, null);
        for (ExpiredLease lease : expired) {
            finishAttempt(lease.id(), lease.claimToken(), lease.attemptCount() + 1, lease.replayCount(), lost);
        }
        return expired.size();
    }

    private boolean finishAttempt(
            long id, String claimToken, int attemptNumber, int replayNumber, AttemptResult result) {
        DeliveryStatus next = switch (result.outcome()) {
            case SUCCESS -> DeliveryStatus.DELIVERED;
            case PERMANENT_FAILURE -> DeliveryStatus.DEAD_LETTER;
            case RETRYABLE_FAILURE, LEASE_EXPIRED -> retryPolicy.isExhausted(attemptNumber)
                    ? DeliveryStatus.DEAD_LETTER
                    : DeliveryStatus.RETRY_WAIT;
        };
        boolean retry = next == DeliveryStatus.RETRY_WAIT;
        Long delayMicros = retry ? micros(retryPolicy.delayAfter(attemptNumber, result.retryAfter())) : null;
        String error = truncate(result.error(), 500);

        // The locked_by condition is the fencing check. INTERVAL NULL yields NULL.
        int updated = jdbc.sql("""
                        UPDATE outbox_events
                        SET status = :status, attempt_count = :attempt, locked_by = NULL, lease_until = NULL,
                            next_attempt_at = UTC_TIMESTAMP(6) + INTERVAL :delayMicros MICROSECOND,
                            completed_at = IF(:retry, NULL, UTC_TIMESTAMP(6)),
                            last_status_code = :statusCode, last_error = :error
                        WHERE id = :id AND status = 'IN_PROGRESS' AND locked_by = :token
                        """)
                .param("status", next.name())
                .param("attempt", attemptNumber)
                .param("delayMicros", delayMicros)
                .param("retry", retry)
                .param("statusCode", result.statusCode())
                .param("error", error)
                .param("id", id)
                .param("token", claimToken)
                .update();
        if (updated == 0) {
            return false;
        }
        jdbc.sql("""
                        INSERT INTO delivery_attempts
                            (outbox_event_id, replay_number, attempt_number, outcome, status_code,
                             error_message, response_snippet, duration_ms, worker_id)
                        VALUES (:id, :replay, :attempt, :outcome, :statusCode, :error, :snippet, :durationMs, :worker)
                        """)
                .param("id", id)
                .param("replay", replayNumber)
                .param("attempt", attemptNumber)
                .param("outcome", result.outcome().name())
                .param("statusCode", result.statusCode())
                .param("error", error)
                .param("snippet", truncate(result.responseSnippet(), 1000))
                .param("durationMs", result.durationMs())
                .param("worker", claimToken)
                .update();
        return true;
    }

    private static long micros(Duration duration) {
        return duration.toNanos() / 1000;
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
