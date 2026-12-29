package com.portfolio.webhook.dispatch;

import com.portfolio.webhook.domain.AttemptOutcome;
import java.time.Duration;

/**
 * @param statusCode null when no HTTP response arrived
 * @param retryAfter null unless the receiver sent a usable Retry-After header
 */
public record AttemptResult(
        AttemptOutcome outcome,
        Integer statusCode,
        String error,
        String responseSnippet,
        Integer durationMs,
        Duration retryAfter) {}
