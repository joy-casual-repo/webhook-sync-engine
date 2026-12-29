package com.portfolio.webhook.dispatch;

/**
 * An outbox row leased to this worker, with everything needed to send it.
 *
 * @param claimToken value of locked_by; every later write must match it
 */
public record ClaimedDelivery(
        long id,
        String claimToken,
        String eventId,
        String eventType,
        String payload,
        int attemptCount,
        int replayCount,
        long tenantId,
        Integer rateLimitCapacity,
        Integer rateLimitPerSecond,
        long subscriptionId,
        String targetUrl,
        String signingSecret) {

    @Override
    public String toString() {
        // Keeps the payload and signing secret out of logs.
        return "ClaimedDelivery[id=" + id + ", eventId=" + eventId + "]";
    }
}
