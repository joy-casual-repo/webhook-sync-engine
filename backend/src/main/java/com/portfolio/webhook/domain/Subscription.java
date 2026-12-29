package com.portfolio.webhook.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** The signing secret is deliberately not mapped: only the dispatcher reads it. */
@Entity
@Table(name = "subscriptions")
public class Subscription {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long tenantId;
    private String name;
    private String eventType;
    private String targetUrl;
    private boolean active;

    protected Subscription() {}

    public Long getId() {
        return id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public String getName() {
        return name;
    }

    public String getEventType() {
        return eventType;
    }

    public String getTargetUrl() {
        return targetUrl;
    }

    public boolean isActive() {
        return active;
    }
}
