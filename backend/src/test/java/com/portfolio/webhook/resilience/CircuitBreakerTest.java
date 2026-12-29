package com.portfolio.webhook.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import com.portfolio.webhook.resilience.CircuitBreaker.Permit;
import com.portfolio.webhook.resilience.CircuitBreaker.State;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class CircuitBreakerTest {

    private final AtomicLong clock = new AtomicLong();
    private final CircuitBreaker breaker = new CircuitBreaker(3, Duration.ofSeconds(10), 2, clock::get);

    @Test
    void opensAfterConsecutiveFailuresAndReportsTheWait() {
        fail(3);

        advance(4);
        Permit denied = breaker.tryAcquire();

        assertThat(denied.granted()).isFalse();
        assertThat(denied.retryIn()).isEqualTo(Duration.ofSeconds(6));
        assertThat(state()).isEqualTo(State.OPEN);
    }

    @Test
    void aSuccessResetsTheFailureCount() {
        fail(2);
        breaker.onSuccess(breaker.tryAcquire());
        fail(2);

        assertThat(state()).isEqualTo(State.CLOSED);
    }

    @Test
    void halfOpenLimitsProbesAndClosesWhenAllSucceed() {
        fail(3);
        advance(10);

        Permit first = breaker.tryAcquire();
        Permit second = breaker.tryAcquire();
        assertThat(first.granted()).isTrue();
        assertThat(second.granted()).isTrue();
        assertThat(breaker.tryAcquire().granted()).isFalse();

        breaker.onSuccess(first);
        assertThat(state()).isEqualTo(State.HALF_OPEN);
        breaker.onSuccess(second);
        assertThat(state()).isEqualTo(State.CLOSED);
    }

    @Test
    void aFailedProbeReopensForTheFullDuration() {
        fail(3);
        advance(10);
        breaker.onFailure(breaker.tryAcquire());

        assertThat(state()).isEqualTo(State.OPEN);
        assertThat(breaker.tryAcquire().retryIn()).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void ignoresResultsOfCallsStartedBeforeTheCircuitOpened() {
        Permit slowCall = breaker.tryAcquire();
        fail(3);
        advance(10);
        breaker.tryAcquire();

        breaker.onSuccess(slowCall);
        breaker.onSuccess(slowCall);

        assertThat(state()).isEqualTo(State.HALF_OPEN);
    }

    @Test
    void aReleasedProbeCanBeTakenAgain() {
        fail(3);
        advance(10);
        breaker.tryAcquire();
        breaker.release(breaker.tryAcquire());

        assertThat(breaker.tryAcquire().granted()).isTrue();
    }

    private void fail(int times) {
        for (int i = 0; i < times; i++) {
            breaker.onFailure(breaker.tryAcquire());
        }
    }

    private void advance(int seconds) {
        clock.addAndGet(Duration.ofSeconds(seconds).toNanos());
    }

    private State state() {
        return breaker.snapshot().state();
    }
}
