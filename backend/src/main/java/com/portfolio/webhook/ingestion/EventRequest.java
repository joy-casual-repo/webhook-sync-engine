package com.portfolio.webhook.ingestion;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record EventRequest(@NotBlank @Size(max = 100) String eventType, @NotNull JsonNode payload) {}
