-- Demo profile only. The secrets below are throwaway values.
INSERT INTO tenants (slug, name, rate_limit_capacity, rate_limit_per_second)
VALUES ('acme', 'Acme Corp', 100, 50)
ON DUPLICATE KEY UPDATE name = 'Acme Corp';

INSERT INTO subscriptions (tenant_id, name, event_type, target_url, signing_secret)
SELECT t.id, s.name, s.event_type, CONCAT('${mockBaseUrl}?endpoint=', s.name), CONCAT('demo-secret-', s.name)
FROM tenants t
JOIN (
    SELECT 'inventory' AS name, 'order.created' AS event_type
    UNION ALL SELECT 'billing', 'order.created'
    UNION ALL SELECT 'analytics', 'order.created'
    UNION ALL SELECT 'ledger', 'payment.captured'
) s
WHERE t.slug = 'acme'
ON DUPLICATE KEY UPDATE target_url = CONCAT('${mockBaseUrl}?endpoint=', s.name);
