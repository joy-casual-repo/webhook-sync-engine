package com.portfolio.webhook.ingestion;

import com.portfolio.webhook.domain.Subscription;
import com.portfolio.webhook.repository.SubscriptionRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class OutboxWriter {

    record Accepted(String eventId, String requestHash, int deliveries) {}

    private final SubscriptionRepository subscriptions;
    private final JdbcTemplate jdbcTemplate;
    private final JdbcClient jdbc;

    OutboxWriter(SubscriptionRepository subscriptions, JdbcTemplate jdbcTemplate, JdbcClient jdbc) {
        this.subscriptions = subscriptions;
        this.jdbcTemplate = jdbcTemplate;
        this.jdbc = jdbc;
    }

    Optional<Accepted> findAccepted(long tenantId, String idempotencyKey) {
        return jdbc.sql("""
                        SELECT event_id, request_hash, COUNT(*) AS deliveries
                        FROM outbox_events
                        WHERE tenant_id = ? AND idempotency_key = ?
                        GROUP BY event_id, request_hash
                        LIMIT 1
                        """)
                .params(tenantId, idempotencyKey)
                .query((rs, n) -> new Accepted(
                        rs.getString("event_id"), rs.getString("request_hash"), rs.getInt("deliveries")))
                .optional();
    }

    /** One row per active subscriber, all or nothing. */
    @Transactional
    public EventReceipt fanOut(
            long tenantId, String idempotencyKey, String requestHash, String eventType, String payload) {
        List<Subscription> targets =
                subscriptions.findByTenantIdAndEventTypeAndActiveTrueOrderById(tenantId, eventType);
        if (targets.isEmpty()) {
            return new EventReceipt(null, 0, false);
        }
        String eventId = UUID.randomUUID().toString();
        jdbcTemplate.batchUpdate("""
                        INSERT INTO outbox_events
                            (event_id, tenant_id, subscription_id, idempotency_key, request_hash, event_type, payload)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """,
                targets.stream()
                        .map(s -> new Object[] {
                            eventId, tenantId, s.getId(), idempotencyKey, requestHash, eventType, payload
                        })
                        .toList());
        return new EventReceipt(eventId, targets.size(), false);
    }
}
