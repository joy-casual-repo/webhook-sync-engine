package com.portfolio.webhook.dispatch;

import com.portfolio.webhook.config.WebhookProperties;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Polls the outbox and hands each claimed row to its own virtual thread. */
@Component
@ConditionalOnProperty(name = "webhook.dispatcher.enabled", matchIfMissing = true)
class OutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(OutboxDispatcher.class);

    private final OutboxRepository outbox;
    private final DeliveryWorker worker;
    private final int batchSize;
    private final int maxConcurrency;
    private final long shutdownWaitMs;
    private final Semaphore slots;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private volatile boolean running = true;

    OutboxDispatcher(OutboxRepository outbox, DeliveryWorker worker, WebhookProperties properties) {
        this.outbox = outbox;
        this.worker = worker;
        this.batchSize = properties.dispatcher().batchSize();
        this.maxConcurrency = properties.dispatcher().maxConcurrency();
        this.shutdownWaitMs = properties.http().requestTimeout().toMillis() + 2000;
        this.slots = new Semaphore(maxConcurrency);
    }

    /** Keeps claiming until the backlog or the free slots run out. */
    @Scheduled(fixedDelayString = "${webhook.dispatcher.poll-interval}")
    void poll() {
        while (running) {
            // Reserve slots first and claim only that many rows. A row claimed without a free slot
            // would sit in memory while its lease runs down.
            int reserved = Math.min(batchSize, slots.availablePermits());
            if (reserved == 0 || !slots.tryAcquire(reserved)) {
                return;
            }
            List<ClaimedDelivery> claimed = List.of();
            try {
                claimed = outbox.claimDue(reserved);
            } finally {
                slots.release(reserved - claimed.size());
            }
            claimed.forEach(delivery -> executor.execute(() -> run(delivery)));
            if (claimed.size() < reserved) {
                return;
            }
        }
    }

    private void run(ClaimedDelivery delivery) {
        try {
            worker.deliver(delivery);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            // The row stays IN_PROGRESS and the reaper recovers it when the lease expires.
            log.error("Delivery of {} failed unexpectedly", delivery, e);
        } finally {
            slots.release();
        }
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        running = false;
        // All slots free means nothing is in flight.
        if (!slots.tryAcquire(maxConcurrency, shutdownWaitMs, TimeUnit.MILLISECONDS)) {
            log.warn("Stopping with deliveries in flight; their leases will be reaped");
        }
        executor.shutdownNow();
    }
}
