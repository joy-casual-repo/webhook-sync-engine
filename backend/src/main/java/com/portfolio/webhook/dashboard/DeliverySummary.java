package com.portfolio.webhook.dashboard;

import com.portfolio.webhook.domain.DeliveryStatus;
import java.time.Instant;

public record DeliverySummary(
        long id,
        String eventId,
        String tenant,
        String subscription,
        String eventType,
        DeliveryStatus status,
        int attemptCount,
        int replayCount,
        Integer lastStatusCode,
        String lastError,
        Instant createdAt,
        Instant nextAttemptAt,
        Instant completedAt) {}
