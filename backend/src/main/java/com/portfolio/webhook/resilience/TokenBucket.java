package com.portfolio.webhook.resilience;

import java.time.Duration;
import java.util.function.LongSupplier;

/** Refills lazily on each call, so it needs no background thread. */
public final class TokenBucket {

    private static final double NANOS_PER_SECOND = 1_000_000_000d;

    private final int capacity;
    private final double tokensPerNano;
    private final LongSupplier nanoClock;

    private double tokens;
    private long lastRefill;

    public TokenBucket(int capacity, int refillPerSecond, LongSupplier nanoClock) {
        this.capacity = capacity;
        this.tokensPerNano = refillPerSecond / NANOS_PER_SECOND;
        this.nanoClock = nanoClock;
        this.tokens = capacity;
        this.lastRefill = nanoClock.getAsLong();
    }

    /** Takes a token and returns zero, or takes nothing and returns the wait until one is available. */
    public synchronized Duration tryConsume() {
        long now = nanoClock.getAsLong();
        tokens = Math.min(capacity, tokens + (now - lastRefill) * tokensPerNano);
        lastRefill = now;
        if (tokens >= 1) {
            tokens--;
            return Duration.ZERO;
        }
        return Duration.ofNanos((long) Math.ceil((1 - tokens) / tokensPerNano));
    }
}
