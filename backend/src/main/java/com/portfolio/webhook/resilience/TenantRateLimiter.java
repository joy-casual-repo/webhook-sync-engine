package com.portfolio.webhook.resilience;

import com.portfolio.webhook.config.WebhookProperties;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.stereotype.Component;

/** Per instance: with N application instances a tenant's effective limit is N times higher. */
@Component
public class TenantRateLimiter {

    private record Limited(int capacity, int perSecond, TokenBucket bucket) {}

    private final ConcurrentMap<Long, Limited> buckets = new ConcurrentHashMap<>();
    private final WebhookProperties.RateLimiter defaults;

    TenantRateLimiter(WebhookProperties properties) {
        this.defaults = properties.rateLimiter();
    }

    /**
     * @param capacity  tenant override, or null for the default
     * @param perSecond tenant override, or null for the default
     * @return zero if the call may proceed, otherwise how long to wait
     */
    public Duration tryConsume(long tenantId, Integer capacity, Integer perSecond) {
        int cap = capacity != null ? capacity : defaults.defaultCapacity();
        int rate = perSecond != null ? perSecond : defaults.defaultRefillPerSecond();
        return buckets.compute(tenantId, (id, current) ->
                        current != null && current.capacity() == cap && current.perSecond() == rate
                                ? current
                                : new Limited(cap, rate, new TokenBucket(cap, rate, System::nanoTime)))
                .bucket()
                .tryConsume();
    }
}
