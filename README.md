# Fault-Tolerant Webhook & API Sync Engine

Accepts events over HTTP and delivers them to every subscriber as signed webhooks, even when subscribers are slow, failing or down. A live React dashboard lets you break subscribers and watch the engine recover.

**Stack:** Java 21, Spring Boot 3.5, MySQL 8.0, Flyway · React 19, Vite, Tailwind CSS, Recharts

## What it does

- **Transactional outbox:** one request stores one row per subscriber in a single transaction, then returns `202`.
- **Idempotent ingestion:** repeating an `Idempotency-Key` returns the original event. Reusing it with a different body returns `422`.
- **Concurrent dispatch:** several instances can share one database, using `FOR UPDATE SKIP LOCKED` and leases.
- **Failure handling:** exponential backoff with jitter, a circuit breaker per subscription and a rate limit per tenant.
- **Dead-letter queue:** single and batch replay, with every attempt kept in an audit table.
- **Chaos testing:** a built-in mock receiver with adjustable failure rate, status code and latency.

## How it works

```mermaid
flowchart LR
    P[Producer] -->|POST /api/v1/events| I[Ingestion]
    I -->|one row per subscriber| DB[(MySQL outbox)]
    DB -->|claim up to 50, SKIP LOCKED| D[Dispatcher]
    D --> W[Virtual threads<br/>breaker, rate limit]
    W -->|signed POST| S[Subscribers]
    W -->|result and attempt log| DB
    R[Lease reaper] -->|recover lost deliveries| DB
    UI[React Control Room] -->|poll every 2 s| A[Dashboard API]
    A --> DB
```

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> IN_PROGRESS: claimed
    RETRY_WAIT --> IN_PROGRESS: due again
    IN_PROGRESS --> DELIVERED: 2xx
    IN_PROGRESS --> RETRY_WAIT: retryable failure or held back
    IN_PROGRESS --> DEAD_LETTER: permanent failure or out of attempts
    DEAD_LETTER --> PENDING: replayed
```

`408`, `429`, `5xx`, timeouts and connection errors are retried. Any other non-`2xx` response is permanent.

## Run it

You need Java 21, Maven, Node 20 or 22, and either Docker or a local MySQL 8.0.

**1. Database.** With Docker, this starts MySQL on port 3307:

```sh
docker compose up -d
```

Or with your own MySQL, run the following, then set the environment variable `DB_PORT=3306` before step 2:

```sql
CREATE DATABASE webhook_engine;
CREATE USER 'webhook'@'localhost' IDENTIFIED BY 'webhook_dev_only';
GRANT ALL ON webhook_engine.* TO 'webhook'@'localhost';
```

**2. Backend.** The `demo` profile adds a tenant and four subscriptions that point at the mock receiver:

```sh
cd backend
mvn spring-boot:run "-Dspring-boot.run.profiles=demo"
```

**3. Dashboard.** In a second terminal, then open http://localhost:5173:

```sh
cd frontend
npm install
npm run dev
```

### Try it

1. Click **Send 50 events**. Each event goes to three subscribers, so 150 deliveries arrive.
2. Click **Break** on `billing`. Set `analytics` to **404 · to DLQ** and break it too. Send another 50.
3. `billing`'s circuit opens and its deliveries wait. `analytics` fills the DLQ. `inventory` is unaffected.
4. Click **Heal all**, then **Replay all**. Everything is delivered.

## Design decisions

**The claim index does not start with `status`.** With an index on `(status, next_attempt_at)`, the query needs a sort, and InnoDB locks every row it reads. In a test with 3,000 due rows, claiming 50 locked all of them and a second worker got nothing. Here `next_attempt_at` is only set on claimable rows, so an index on it alone locks exactly 50.

**Leases are fenced.** Database locks are released before the HTTP call, and a 60-second lease protects the row instead. Each claim has a unique token that every later write must match, so a stalled worker cannot overwrite the result of the worker that replaced it.

**Delivery is at-least-once.** A crash between sending and recording the result causes a second send. Exactly-once is not possible over plain HTTP, so `X-Event-Id` stays the same across retries and replays for receivers to deduplicate on.

**Waiting is not failing.** Deliveries held back by an open circuit or the rate limiter do not use up an attempt. A lost lease does, so an event that crashes its worker cannot retry forever.

**The circuit breaker ignores stale results.** Each state change starts a new generation. A slow call that began before the circuit opened cannot close it again.

**The database enforces valid states.** A `CHECK` constraint rejects combinations such as a delivered row that still holds a lease.

**Payloads are stored as text.** MySQL's `JSON` type reorders keys and can lose numeric precision. Whitespace is normalised, but key order and numbers are kept as sent.

## Verifying a webhook

Each request carries `X-Event-Id`, `X-Event-Type`, `X-Timestamp` (Unix seconds) and `X-Signature`:

```
X-Signature: sha256=<hex HMAC-SHA256 of "{X-Timestamp}.{raw body}">
```

Receivers should compute the same value with their secret, compare in constant time, and reject old timestamps.

## API

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/api/v1/events` | Accept an event. Needs `X-Tenant-Id` and `Idempotency-Key` headers |
| `GET` | `/api/v1/deliveries` | Newest deliveries. Page with `beforeId` and `limit` |
| `GET` | `/api/v1/deliveries/{id}` | Payload and attempt history |
| `GET` | `/api/v1/subscriptions` | Subscriptions with circuit state |
| `GET` | `/api/v1/metrics/live` | Current counts and the last two minutes of activity |
| `GET` | `/api/v1/dlq` | Dead letters, newest first |
| `POST` | `/api/v1/dlq/{id}/replay` | Replay one |
| `POST` | `/api/v1/dlq/replay-batch` | Replay `{"ids": [...]}`, or the oldest 1,000 without a body |
| `GET`, `POST` | `/mock-receiver/config` | Read or set failure rate, status code and latency |
| `POST` | `/mock-receiver/webhook?endpoint=name` | The mock subscriber |

```sh
curl -i http://localhost:8080/api/v1/events \
  -H "Content-Type: application/json" \
  -H "X-Tenant-Id: acme" \
  -H "Idempotency-Key: order-1001" \
  -d '{"eventType": "order.created", "payload": {"orderId": 1001}}'
```

Timeouts, retry limits, breaker thresholds and rate limits are set in [application.yml](backend/src/main/resources/application.yml).

## Tests

```sh
cd backend
mvn test
```

Integration tests run against a real MySQL 8.0, because H2 does not reproduce InnoDB's locking. They use Testcontainers by default. Without Docker, point `TEST_DB_URL`, `TEST_DB_USER` and `TEST_DB_PASSWORD` at an empty throwaway schema.

They cover, among others:

- eight concurrent workers never claiming the same row
- twenty simultaneous requests with one key storing one event
- a worker that lost its lease being unable to overwrite the new owner
- circuit opening and recovery, timeouts, DLQ replay and signatures

The frontend has no automated tests yet.

## Known limits

- **No authentication.** The tenant is taken from a header, and the dashboard, DLQ and mock receiver are open. Do not expose this publicly.
- **Signing secrets are stored in plain text.** Encrypt them before real use.
- **Target URLs are not restricted.** Letting tenants register their own would need protection against requests to internal addresses.
- **Breakers and rate limits are per instance.** With N instances, a tenant's effective limit is N times higher. Sharing them would need something like Redis.
- **Events with no subscribers are not stored,** so their idempotency key is not remembered.
- **Old rows are never deleted.** A real deployment needs a retention job.
