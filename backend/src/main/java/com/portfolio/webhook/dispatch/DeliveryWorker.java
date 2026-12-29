package com.portfolio.webhook.dispatch;

import com.portfolio.webhook.domain.AttemptOutcome;
import com.portfolio.webhook.resilience.CircuitBreaker;
import com.portfolio.webhook.resilience.CircuitBreakerRegistry;
import com.portfolio.webhook.resilience.TenantRateLimiter;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Takes one leased row through breaker, rate limiter, HTTP call and result. */
@Component
class DeliveryWorker {

    private static final Logger log = LoggerFactory.getLogger(DeliveryWorker.class);
    private static final long DEFER_JITTER_MS = 1000;

    private final CircuitBreakerRegistry breakers;
    private final TenantRateLimiter rateLimiter;
    private final WebhookClient client;
    private final OutboxRepository outbox;

    DeliveryWorker(
            CircuitBreakerRegistry breakers, TenantRateLimiter rateLimiter, WebhookClient client,
            OutboxRepository outbox) {
        this.breakers = breakers;
        this.rateLimiter = rateLimiter;
        this.client = client;
        this.outbox = outbox;
    }

    void deliver(ClaimedDelivery delivery) throws InterruptedException {
        CircuitBreaker breaker = breakers.forSubscription(delivery.subscriptionId());

        // Breaker before rate limiter, so a dead endpoint does not spend the tokens
        // that the tenant's healthy endpoints need.
        CircuitBreaker.Permit permit = breaker.tryAcquire();
        if (!permit.granted()) {
            defer(delivery, permit.retryIn());
            return;
        }

        AttemptResult result = null;
        try {
            Duration wait = rateLimiter.tryConsume(
                    delivery.tenantId(), delivery.rateLimitCapacity(), delivery.rateLimitPerSecond());
            if (wait.isPositive()) {
                defer(delivery, wait);
                return;
            }
            result = client.send(delivery);
        } finally {
            settle(breaker, permit, result);
        }

        if (!outbox.complete(delivery, result)) {
            log.warn("Lease lost before the result of {} was stored; it may be delivered again", delivery);
        }
    }

    private static void settle(CircuitBreaker breaker, CircuitBreaker.Permit permit, AttemptResult result) {
        if (result == null) {
            breaker.release(permit);
        } else if (result.outcome() == AttemptOutcome.RETRYABLE_FAILURE) {
            breaker.onFailure(permit);
        } else {
            // A 4xx is a problem with this event; the endpoint itself is up and answering.
            breaker.onSuccess(permit);
        }
    }

    private void defer(ClaimedDelivery delivery, Duration delay) {
        outbox.defer(delivery, delay.plusMillis(ThreadLocalRandom.current().nextLong(DEFER_JITTER_MS)));
    }
}
