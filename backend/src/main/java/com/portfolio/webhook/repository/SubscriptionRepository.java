package com.portfolio.webhook.repository;

import com.portfolio.webhook.domain.Subscription;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SubscriptionRepository extends JpaRepository<Subscription, Long> {

    /** Ordered so that concurrent fan-outs take their index locks in the same order. */
    List<Subscription> findByTenantIdAndEventTypeAndActiveTrueOrderById(Long tenantId, String eventType);
}
