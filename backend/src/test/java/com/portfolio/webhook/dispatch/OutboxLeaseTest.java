package com.portfolio.webhook.dispatch;

import static org.assertj.core.api.Assertions.assertThat;

import com.portfolio.webhook.IntegrationTest;
import com.portfolio.webhook.domain.AttemptOutcome;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** Drives the lease lifecycle by hand, with the dispatcher and reaper schedules out of the way. */
@TestPropertySource(properties = {"webhook.dispatcher.enabled=false", "webhook.reaper.interval=1h"})
class OutboxLeaseTest extends IntegrationTest {

    private static final AttemptResult OK =
            new AttemptResult(AttemptOutcome.SUCCESS, 200, null, "ok", 5, null);

    @Autowired
    private OutboxRepository outbox;

    @Test
    void concurrentDispatchersNeverClaimTheSameRow() throws Exception {
        long tenant = createTenant();
        createSubscription(tenant, "a", mockUrl(run));
        for (int i = 0; i < 200; i++) {
            sendEvent("k" + i, "{}");
        }

        List<Long> claimed = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(8)) {
            Callable<List<ClaimedDelivery>> claimUntilEmpty = () -> {
                List<ClaimedDelivery> mine = new ArrayList<>();
                List<ClaimedDelivery> batch;
                while (!(batch = outbox.claimDue(10)).isEmpty()) {
                    mine.addAll(batch);
                }
                return mine;
            };
            for (Future<List<ClaimedDelivery>> worker : pool.invokeAll(List.of(
                    claimUntilEmpty, claimUntilEmpty, claimUntilEmpty, claimUntilEmpty,
                    claimUntilEmpty, claimUntilEmpty, claimUntilEmpty, claimUntilEmpty))) {
                worker.get().stream().filter(d -> d.tenantId() == tenant).map(ClaimedDelivery::id)
                        .forEach(claimed::add);
            }
        }

        assertThat(claimed).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(deliveryIds(tenant));
    }

    @Test
    void aWorkerThatLostItsLeaseCannotOverwriteTheNewOwner() {
        long tenant = createTenant();
        createSubscription(tenant, "a", mockUrl(run));
        sendEvent("k1", "{}");
        ClaimedDelivery stalled = claim(tenant);

        expireLease(stalled);
        outbox.reapExpiredLeases();
        assertThat(statuses(tenant)).containsExactly("RETRY_WAIT");
        makeDue(stalled);
        ClaimedDelivery newOwner = claim(tenant);

        assertThat(outbox.complete(stalled, OK)).isFalse();
        assertThat(statuses(tenant)).containsExactly("IN_PROGRESS");
        assertThat(outbox.complete(newOwner, OK)).isTrue();
        assertThat(statuses(tenant)).containsExactly("DELIVERED");
        assertThat(outcomes(newOwner.id())).containsExactly("LEASE_EXPIRED", "SUCCESS");
    }

    @Test
    void anEventThatKeepsKillingItsWorkerEndsInTheDlq() {
        long tenant = createTenant();
        createSubscription(tenant, "a", mockUrl(run));
        sendEvent("k1", "{}");

        for (int i = 0; i < 3; i++) {
            ClaimedDelivery delivery = claim(tenant);
            expireLease(delivery);
            outbox.reapExpiredLeases();
            if (i < 2) {
                makeDue(delivery);
            }
        }

        assertThat(statuses(tenant)).containsExactly("DEAD_LETTER");
    }

    private ClaimedDelivery claim(long tenant) {
        return outbox.claimDue(1000).stream().filter(d -> d.tenantId() == tenant).findFirst().orElseThrow();
    }

    private void expireLease(ClaimedDelivery delivery) {
        jdbc.sql("UPDATE outbox_events SET lease_until = UTC_TIMESTAMP(6) - INTERVAL 1 DAY WHERE id = ?")
                .param(delivery.id()).update();
    }

    private void makeDue(ClaimedDelivery delivery) {
        jdbc.sql("UPDATE outbox_events SET next_attempt_at = UTC_TIMESTAMP(6) - INTERVAL 1 DAY WHERE id = ?")
                .param(delivery.id()).update();
    }
}
