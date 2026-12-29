package com.portfolio.webhook.domain;

public enum DeliveryStatus {
    PENDING,
    IN_PROGRESS,
    RETRY_WAIT,
    DELIVERED,
    DEAD_LETTER
}
