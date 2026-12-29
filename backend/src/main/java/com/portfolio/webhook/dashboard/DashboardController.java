package com.portfolio.webhook.dashboard;

import com.portfolio.webhook.repository.SubscriptionRepository;
import com.portfolio.webhook.resilience.CircuitBreaker;
import com.portfolio.webhook.resilience.CircuitBreakerRegistry;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
class DashboardController {

    private static final int BUCKET_SECONDS = 2;
    private static final int BUCKETS = 60;

    record SubscriptionHealth(
            long id, String name, String eventType, String targetUrl, boolean active,
            CircuitBreaker.Snapshot circuit) {}

    private final DashboardRepository dashboard;
    private final SubscriptionRepository subscriptions;
    private final CircuitBreakerRegistry breakers;

    DashboardController(
            DashboardRepository dashboard, SubscriptionRepository subscriptions, CircuitBreakerRegistry breakers) {
        this.dashboard = dashboard;
        this.subscriptions = subscriptions;
        this.breakers = breakers;
    }

    @GetMapping("/metrics/live")
    LiveMetrics liveMetrics() {
        return dashboard.liveMetrics(BUCKET_SECONDS, BUCKETS);
    }

    @GetMapping("/deliveries")
    List<DeliverySummary> deliveries(
            @RequestParam(required = false) Long beforeId,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return dashboard.recent(beforeId, limit);
    }

    @GetMapping("/deliveries/{id}")
    DeliveryDetail delivery(@PathVariable long id) {
        return dashboard.detail(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown delivery"));
    }

    @GetMapping("/subscriptions")
    List<SubscriptionHealth> subscriptions() {
        return subscriptions.findAll(Sort.by("id")).stream()
                .map(s -> new SubscriptionHealth(
                        s.getId(), s.getName(), s.getEventType(), s.getTargetUrl(), s.isActive(),
                        breakers.forSubscription(s.getId()).snapshot()))
                .toList();
    }
}
