package com.portfolio.webhook.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import com.portfolio.webhook.config.WebhookProperties;
import java.time.Duration;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

class RetryPolicyTest {

    private final RetryPolicy policy = new RetryPolicy(new WebhookProperties(
            new WebhookProperties.Ingestion(DataSize.ofKilobytes(1)),
            new WebhookProperties.Dispatcher(1, 1, Duration.ofSeconds(60)),
            new WebhookProperties.Http(Duration.ofSeconds(1), Duration.ofSeconds(1)),
            new WebhookProperties.Retry(3, Duration.ofSeconds(2), Duration.ofSeconds(30)),
            new WebhookProperties.RateLimiter(1, 1),
            new WebhookProperties.CircuitBreaker(1, Duration.ofSeconds(1), 1)));

    @RepeatedTest(50)
    void doublesWithJitterUpToTheMaximum() {
        assertThat(policy.delayAfter(1, null)).isBetween(Duration.ofSeconds(1), Duration.ofSeconds(2));
        assertThat(policy.delayAfter(3, null)).isBetween(Duration.ofSeconds(4), Duration.ofSeconds(8));
        assertThat(policy.delayAfter(500, null)).isBetween(Duration.ofSeconds(15), Duration.ofSeconds(30));
    }

    @Test
    void honoursRetryAfterUpToTheMaximum() {
        assertThat(policy.delayAfter(1, Duration.ofSeconds(20))).isEqualTo(Duration.ofSeconds(20));
        assertThat(policy.delayAfter(1, Duration.ofDays(1))).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void isExhaustedAtMaxAttempts() {
        assertThat(policy.isExhausted(2)).isFalse();
        assertThat(policy.isExhausted(3)).isTrue();
    }
}
