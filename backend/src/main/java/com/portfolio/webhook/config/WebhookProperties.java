package com.portfolio.webhook.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("webhook")
public record WebhookProperties(
        @NotNull @Valid Ingestion ingestion,
        @NotNull @Valid Dispatcher dispatcher,
        @NotNull @Valid Http http,
        @NotNull @Valid Retry retry,
        @NotNull @Valid RateLimiter rateLimiter,
        @NotNull @Valid CircuitBreaker circuitBreaker) {

    public WebhookProperties {
        if (dispatcher != null && http != null
                && dispatcher.leaseDuration().compareTo(http.requestTimeout().multipliedBy(2)) < 0) {
            throw new IllegalArgumentException(
                    "webhook.dispatcher.lease-duration must be at least twice webhook.http.request-timeout, "
                            + "otherwise healthy deliveries are reaped and sent twice");
        }
    }

    public record Ingestion(@NotNull DataSize maxPayloadSize) {}

    public record Dispatcher(
            @Positive int batchSize,
            @Positive int maxConcurrency,
            @NotNull Duration leaseDuration) {}

    /** {@code requestTimeout} covers the whole exchange: connect, headers and body. */
    public record Http(@NotNull Duration connectTimeout, @NotNull Duration requestTimeout) {}

    public record Retry(@Positive int maxAttempts, @NotNull Duration baseDelay, @NotNull Duration maxDelay) {}

    public record RateLimiter(@Positive int defaultCapacity, @Positive int defaultRefillPerSecond) {}

    public record CircuitBreaker(
            @Positive int failureThreshold,
            @NotNull Duration openDuration,
            @Positive int halfOpenMaxCalls) {}
}
