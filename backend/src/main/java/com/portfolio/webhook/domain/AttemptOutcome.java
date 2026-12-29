package com.portfolio.webhook.domain;

public enum AttemptOutcome {
    SUCCESS,
    RETRYABLE_FAILURE,
    PERMANENT_FAILURE,
    /** The worker vanished mid-delivery, so whether the receiver got the event is unknown. */
    LEASE_EXPIRED
}
