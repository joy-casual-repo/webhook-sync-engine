package com.portfolio.webhook.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class TokenBucketTest {

    private final AtomicLong clock = new AtomicLong();
    private final TokenBucket bucket = new TokenBucket(2, 10, clock::get);

    @Test
    void allowsABurstThenReportsTheWait() {
        assertThat(bucket.tryConsume()).isZero();
        assertThat(bucket.tryConsume()).isZero();
        assertThat(bucket.tryConsume()).isBetween(Duration.ofMillis(99), Duration.ofMillis(101));
    }

    @Test
    void refillsOverTimeButNeverAboveCapacity() {
        bucket.tryConsume();
        bucket.tryConsume();
        clock.addAndGet(Duration.ofMinutes(1).toNanos());

        assertThat(bucket.tryConsume()).isZero();
        assertThat(bucket.tryConsume()).isZero();
        assertThat(bucket.tryConsume()).isPositive();
    }
}
