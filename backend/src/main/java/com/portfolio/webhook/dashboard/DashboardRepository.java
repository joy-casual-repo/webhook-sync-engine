package com.portfolio.webhook.dashboard;

import com.portfolio.webhook.domain.AttemptOutcome;
import com.portfolio.webhook.domain.DeliveryStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.LongStream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Read-only queries behind the control room. They cover all tenants: this is an operator view. */
@Repository
public class DashboardRepository {

    private static final String SUMMARY = """
            SELECT o.id, o.event_id, t.slug, s.name, o.event_type, o.status, o.attempt_count, o.replay_count,
                   o.last_status_code, o.last_error, o.created_at, o.next_attempt_at, o.completed_at
            FROM outbox_events o
            JOIN tenants t ON t.id = o.tenant_id
            JOIN subscriptions s ON s.id = o.subscription_id
            """;

    private final JdbcClient jdbc;

    DashboardRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Newest first. Pages by id rather than OFFSET, so new rows do not shift later pages. */
    List<DeliverySummary> recent(Long beforeId, int limit) {
        return jdbc.sql(SUMMARY + " WHERE o.id < :before ORDER BY o.id DESC LIMIT :limit")
                .param("before", beforeId != null ? beforeId : Long.MAX_VALUE)
                .param("limit", limit)
                .query(DashboardRepository::summary)
                .list();
    }

    public List<DeliverySummary> deadLetters(int limit) {
        return jdbc.sql(SUMMARY + " WHERE o.status = 'DEAD_LETTER' ORDER BY o.completed_at DESC LIMIT :limit")
                .param("limit", limit)
                .query(DashboardRepository::summary)
                .list();
    }

    Optional<DeliveryDetail> detail(long id) {
        return jdbc.sql(SUMMARY + " WHERE o.id = ?").param(id).query(DashboardRepository::summary).optional()
                .map(summary -> new DeliveryDetail(summary, payload(id), attempts(id)));
    }

    private String payload(long id) {
        return jdbc.sql("SELECT payload FROM outbox_events WHERE id = ?").param(id).query(String.class).single();
    }

    private List<DeliveryDetail.Attempt> attempts(long id) {
        return jdbc.sql("""
                        SELECT replay_number, attempt_number, outcome, status_code, error_message,
                               response_snippet, duration_ms, attempted_at
                        FROM delivery_attempts
                        WHERE outbox_event_id = ?
                        ORDER BY replay_number, attempt_number
                        """)
                .param(id)
                .query((rs, n) -> new DeliveryDetail.Attempt(
                        rs.getInt("replay_number"), rs.getInt("attempt_number"),
                        AttemptOutcome.valueOf(rs.getString("outcome")),
                        rs.getObject("status_code", Integer.class), rs.getString("error_message"),
                        rs.getString("response_snippet"), rs.getObject("duration_ms", Integer.class),
                        instant(rs, "attempted_at")))
                .list();
    }

    LiveMetrics liveMetrics(int bucketSeconds, int buckets) {
        // Leaves out the bucket still filling up, which would always look like a drop in traffic.
        long end = jdbc.sql("SELECT FLOOR(UNIX_TIMESTAMP() / ?) * ?")
                .params(bucketSeconds, bucketSeconds).query(Long.class).single();
        long start = end - (long) bucketSeconds * buckets;

        Map<Long, Long> ingested = countPerBucket("outbox_events", "created_at", "TRUE", start, end, bucketSeconds);
        Map<Long, Long> delivered = countPerBucket(
                "outbox_events", "completed_at", "status = 'DELIVERED'", start, end, bucketSeconds);
        Map<Long, Long> dead = countPerBucket(
                "outbox_events", "completed_at", "status = 'DEAD_LETTER'", start, end, bucketSeconds);
        Map<Long, Long> retried = countPerBucket(
                "delivery_attempts", "attempted_at", "outcome = 'RETRYABLE_FAILURE'", start, end, bucketSeconds);

        List<LiveMetrics.Bucket> series = LongStream.range(0, buckets)
                .map(i -> start + i * bucketSeconds)
                .mapToObj(t -> new LiveMetrics.Bucket(
                        t, ingested.getOrDefault(t, 0L), delivered.getOrDefault(t, 0L),
                        retried.getOrDefault(t, 0L), dead.getOrDefault(t, 0L)))
                .toList();
        return new LiveMetrics(bucketSeconds, currentCounts(), series);
    }

    /** Skips DELIVERED: it only ever grows, so counting it every two seconds would get slower forever. */
    private LiveMetrics.Current currentCounts() {
        Map<String, Long> counts = new HashMap<>();
        jdbc.sql("""
                        SELECT status, COUNT(*) AS total FROM outbox_events
                        WHERE status IN ('PENDING', 'IN_PROGRESS', 'RETRY_WAIT', 'DEAD_LETTER')
                        GROUP BY status
                        """)
                .query(rs -> {
                    counts.put(rs.getString("status"), rs.getLong("total"));
                });
        return new LiveMetrics.Current(
                counts.getOrDefault("PENDING", 0L), counts.getOrDefault("IN_PROGRESS", 0L),
                counts.getOrDefault("RETRY_WAIT", 0L), counts.getOrDefault("DEAD_LETTER", 0L));
    }

    /** Table, column and filter are constants from this class, never request input. */
    private Map<Long, Long> countPerBucket(
            String table, String timeColumn, String filter, long start, long end, int bucketSeconds) {
        Map<Long, Long> counts = new HashMap<>();
        jdbc.sql("""
                        SELECT FLOOR(UNIX_TIMESTAMP(%2$s) / :size) * :size AS bucket, COUNT(*) AS total
                        FROM %1$s
                        WHERE %3$s AND %2$s >= FROM_UNIXTIME(:start) AND %2$s < FROM_UNIXTIME(:end)
                        GROUP BY bucket
                        """.formatted(table, timeColumn, filter))
                .param("size", bucketSeconds)
                .param("start", start)
                .param("end", end)
                .query(rs -> {
                    counts.put(rs.getLong("bucket"), rs.getLong("total"));
                });
        return counts;
    }

    private static DeliverySummary summary(ResultSet rs, int rowNum) throws SQLException {
        return new DeliverySummary(
                rs.getLong("id"), rs.getString("event_id"), rs.getString("slug"), rs.getString("name"),
                rs.getString("event_type"), DeliveryStatus.valueOf(rs.getString("status")),
                rs.getInt("attempt_count"), rs.getInt("replay_count"),
                rs.getObject("last_status_code", Integer.class), rs.getString("last_error"),
                instant(rs, "created_at"), instant(rs, "next_attempt_at"), instant(rs, "completed_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        LocalDateTime value = rs.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
