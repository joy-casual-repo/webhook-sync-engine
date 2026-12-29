package com.portfolio.webhook.dispatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class LeaseReaper {

    private static final Logger log = LoggerFactory.getLogger(LeaseReaper.class);

    private final OutboxRepository outbox;

    LeaseReaper(OutboxRepository outbox) {
        this.outbox = outbox;
    }

    @Scheduled(fixedDelayString = "${webhook.reaper.interval}")
    void reap() {
        int recovered = outbox.reapExpiredLeases();
        if (recovered > 0) {
            log.warn("Recovered {} deliveries with expired leases", recovered);
        }
    }
}
