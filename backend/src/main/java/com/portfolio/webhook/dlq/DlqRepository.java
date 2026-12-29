package com.portfolio.webhook.dlq;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Replays put the row back in the queue with a fresh retry budget. The event id is unchanged, so
 * receivers can still deduplicate, and earlier attempts stay in the audit log. The status condition
 * makes a double click harmless: the second replay matches nothing.
 */
@Repository
class DlqRepository {

    private static final String REQUEUE = """
            UPDATE outbox_events
            SET status = 'PENDING', attempt_count = 0, replay_count = replay_count + 1,
                next_attempt_at = UTC_TIMESTAMP(6), completed_at = NULL
            WHERE status = 'DEAD_LETTER'
            """;

    private final JdbcClient jdbc;

    DlqRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public int replay(List<Long> ids) {
        return jdbc.sql(REQUEUE + " AND id IN (:ids)").param("ids", ids).update();
    }

    /** Oldest first, limited so that one request cannot lock an unbounded number of rows. */
    @Transactional
    public int replayOldest(int limit) {
        return jdbc.sql(REQUEUE + " ORDER BY completed_at LIMIT :limit").param("limit", limit).update();
    }

    boolean exists(long id) {
        return jdbc.sql("SELECT COUNT(*) FROM outbox_events WHERE id = ?").param(id).query(Long.class).single() > 0;
    }

    long count() {
        return jdbc.sql("SELECT COUNT(*) FROM outbox_events WHERE status = 'DEAD_LETTER'")
                .query(Long.class).single();
    }
}
