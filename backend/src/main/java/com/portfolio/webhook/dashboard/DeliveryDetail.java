package com.portfolio.webhook.dashboard;

import com.portfolio.webhook.domain.AttemptOutcome;
import java.time.Instant;
import java.util.List;

public record DeliveryDetail(DeliverySummary delivery, String payload, List<Attempt> attempts) {

    public record Attempt(
            int replayNumber,
            int attemptNumber,
            AttemptOutcome outcome,
            Integer statusCode,
            String error,
            String responseSnippet,
            Integer durationMs,
            Instant attemptedAt) {}
}
