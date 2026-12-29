package com.portfolio.webhook.resilience;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * Consecutive-failure circuit breaker for one subscription.
 *
 * <p>Every state change starts a new generation, and results carrying an older generation are
 * ignored. Otherwise a slow call that began before the circuit opened could close it again.
 */
public final class CircuitBreaker {

    public enum State { CLOSED, OPEN, HALF_OPEN }

    /** @param retryIn when to ask again; zero if granted */
    public record Permit(boolean granted, long generation, Duration retryIn) {}

    public record Snapshot(State state, int consecutiveFailures, long reopensInMs) {}

    private static final Duration PROBE_WAIT = Duration.ofSeconds(1);

    private final int failureThreshold;
    private final long openNanos;
    private final int halfOpenMaxCalls;
    private final LongSupplier nanoClock;

    private State state = State.CLOSED;
    private long generation;
    private int consecutiveFailures;
    private int probesInFlight;
    private int probeSuccesses;
    private long openedAt;

    public CircuitBreaker(
            int failureThreshold, Duration openDuration, int halfOpenMaxCalls, LongSupplier nanoClock) {
        this.failureThreshold = failureThreshold;
        this.openNanos = openDuration.toNanos();
        this.halfOpenMaxCalls = halfOpenMaxCalls;
        this.nanoClock = nanoClock;
    }

    /** Every granted permit must be returned through exactly one of the three methods below. */
    public synchronized Permit tryAcquire() {
        if (state == State.OPEN) {
            long remaining = remainingOpenNanos();
            if (remaining > 0) {
                return new Permit(false, generation, Duration.ofNanos(remaining));
            }
            moveTo(State.HALF_OPEN);
        }
        if (state == State.HALF_OPEN) {
            if (probesInFlight + probeSuccesses >= halfOpenMaxCalls) {
                return new Permit(false, generation, PROBE_WAIT);
            }
            probesInFlight++;
        }
        return new Permit(true, generation, Duration.ZERO);
    }

    public synchronized void onSuccess(Permit permit) {
        if (permit.generation() != generation) {
            return;
        }
        consecutiveFailures = 0;
        if (state == State.HALF_OPEN) {
            probesInFlight--;
            if (++probeSuccesses >= halfOpenMaxCalls) {
                moveTo(State.CLOSED);
            }
        }
    }

    public synchronized void onFailure(Permit permit) {
        if (permit.generation() != generation) {
            return;
        }
        consecutiveFailures++;
        if (state == State.HALF_OPEN || consecutiveFailures >= failureThreshold) {
            int failures = consecutiveFailures;
            moveTo(State.OPEN);
            consecutiveFailures = failures;
            openedAt = nanoClock.getAsLong();
        }
    }

    /** The call was never made, so it says nothing about the endpoint's health. */
    public synchronized void release(Permit permit) {
        if (permit.generation() == generation && state == State.HALF_OPEN) {
            probesInFlight--;
        }
    }

    public synchronized Snapshot snapshot() {
        long reopensInMs = state == State.OPEN ? Math.max(0, remainingOpenNanos()) / 1_000_000 : 0;
        return new Snapshot(state, consecutiveFailures, reopensInMs);
    }

    private long remainingOpenNanos() {
        return openNanos - (nanoClock.getAsLong() - openedAt);
    }

    private void moveTo(State next) {
        state = next;
        generation++;
        consecutiveFailures = 0;
        probesInFlight = 0;
        probeSuccesses = 0;
    }
}
