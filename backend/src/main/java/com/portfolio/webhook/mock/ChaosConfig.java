package com.portfolio.webhook.mock;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** @param statusCode returned for the requests chosen to fail */
public record ChaosConfig(
        @NotNull @Pattern(regexp = "[a-z0-9-]{1,50}") String endpoint,
        @Min(0) @Max(100) int failurePercent,
        @Min(400) @Max(599) int statusCode,
        @Min(0) @Max(30_000) int latencyMs) {

    static ChaosConfig healthy(String endpoint) {
        return new ChaosConfig(endpoint, 0, 500, 0);
    }
}
