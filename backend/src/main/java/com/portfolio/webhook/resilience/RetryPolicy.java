package com.portfolio.webhook.resilience;

import com.portfolio.webhook.config.WebhookProperties;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Component;

@Component
public class RetryPolicy {

    private final int maxAttempts;
    private final long baseMs;
    private final long maxMs;

    public RetryPolicy(WebhookProperties properties) {
        this.maxAttempts = properties.retry().maxAttempts();
        this.baseMs = properties.retry().baseDelay().toMillis();
        this.maxMs = properties.retry().maxDelay().toMillis();
    }

    public boolean isExhausted(int attemptsMade) {
        return attemptsMade >= maxAttempts;
    }

    /**
     * Exponential backoff with "equal jitter": half the delay is fixed, half random. The fixed half
     * guarantees the receiver a pause; the random half stops failed events returning in one wave.
     *
     * @param retryAfter the receiver's Retry-After, or null. Honoured up to the maximum delay.
     */
    public Duration delayAfter(int attemptsMade, Duration retryAfter) {
        int doublings = Math.min(attemptsMade - 1, 30);
        long ceiling = Math.min(maxMs, baseMs << doublings);
        long half = ceiling / 2;
        long delay = half + ThreadLocalRandom.current().nextLong(ceiling - half + 1);
        if (retryAfter != null) {
            delay = Math.max(delay, Math.min(maxMs, retryAfter.toMillis()));
        }
        return Duration.ofMillis(delay);
    }
}
