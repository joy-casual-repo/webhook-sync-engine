package com.portfolio.webhook.resilience;

import com.portfolio.webhook.config.WebhookProperties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.stereotype.Component;

/** One breaker per subscription, held in memory: each application instance learns independently. */
@Component
public class CircuitBreakerRegistry {

    private final ConcurrentMap<Long, CircuitBreaker> breakers = new ConcurrentHashMap<>();
    private final WebhookProperties.CircuitBreaker settings;

    CircuitBreakerRegistry(WebhookProperties properties) {
        this.settings = properties.circuitBreaker();
    }

    public CircuitBreaker forSubscription(long subscriptionId) {
        return breakers.computeIfAbsent(subscriptionId, id -> new CircuitBreaker(
                settings.failureThreshold(), settings.openDuration(), settings.halfOpenMaxCalls(), System::nanoTime));
    }
}
