package com.portfolio.webhook.ingestion;

/**
 * @param eventId    null when no active subscription matched, so nothing was stored
 * @param deliveries number of subscribers the event was fanned out to
 * @param duplicate  true when this idempotency key had already been accepted
 */
public record EventReceipt(String eventId, int deliveries, boolean duplicate) {}
