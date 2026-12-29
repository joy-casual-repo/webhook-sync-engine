package com.portfolio.webhook;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;

/**
 * Runs the application against a real MySQL 8.0: a Testcontainers one, or without Docker, the
 * empty throwaway schema named by TEST_DB_URL, TEST_DB_USER and TEST_DB_PASSWORD.
 *
 * <p>The context is closed after each class so that its dispatcher stops polling the shared database.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "webhook.dispatcher.poll-interval=50ms",
            "webhook.dispatcher.lease-duration=5s",
            "webhook.http.request-timeout=1s",
            "webhook.retry.max-attempts=3",
            "webhook.retry.base-delay=100ms",
            "webhook.circuit-breaker.open-duration=1s",
            "webhook.mock-receiver.enabled=true"
        })
@DirtiesContext
public abstract class IntegrationTest {

    private static final class Container {
        static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0");

        static {
            MYSQL.start();
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = System.getenv("TEST_DB_URL");
        if (url != null) {
            registry.add("spring.datasource.url", () -> url);
            registry.add("spring.datasource.username", () -> System.getenv("TEST_DB_USER"));
            registry.add("spring.datasource.password", () -> System.getenv("TEST_DB_PASSWORD"));
        } else {
            registry.add("spring.datasource.url", () -> Container.MYSQL.getJdbcUrl()
                    + "?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
            registry.add("spring.datasource.username", Container.MYSQL::getUsername);
            registry.add("spring.datasource.password", Container.MYSQL::getPassword);
        }
    }

    protected static final String SECRET = "test-secret";

    @LocalServerPort
    protected int port;

    @Autowired
    protected TestRestTemplate http;

    @Autowired
    protected JdbcClient jdbc;

    /** Unique per test instance, so leftovers from other tests never match. */
    protected final String run = UUID.randomUUID().toString().substring(0, 8);

    protected long createTenant() {
        jdbc.sql("INSERT INTO tenants (slug, name) VALUES (?, ?)").params(run, run).update();
        return jdbc.sql("SELECT id FROM tenants WHERE slug = ?").param(run).query(Long.class).single();
    }

    protected long createSubscription(long tenantId, String name, String url) {
        jdbc.sql("""
                        INSERT INTO subscriptions (tenant_id, name, event_type, target_url, signing_secret)
                        VALUES (?, ?, 'order.created', ?, ?)
                        """)
                .params(tenantId, name, url, SECRET).update();
        return jdbc.sql("SELECT id FROM subscriptions WHERE tenant_id = ? AND name = ?")
                .params(tenantId, name).query(Long.class).single();
    }

    protected String mockUrl(String endpoint) {
        return "http://localhost:" + port + "/mock-receiver/webhook?endpoint=" + endpoint;
    }

    protected void chaos(String endpoint, int failurePercent, int statusCode, int latencyMs) {
        post("/mock-receiver/config", null, """
                {"endpoint":"%s","failurePercent":%d,"statusCode":%d,"latencyMs":%d}
                """.formatted(endpoint, failurePercent, statusCode, latencyMs));
    }

    protected ResponseEntity<JsonNode> sendEvent(String idempotencyKey, String payload) {
        return post("/api/v1/events", idempotencyKey,
                "{\"eventType\":\"order.created\",\"payload\":" + payload + "}");
    }

    protected ResponseEntity<JsonNode> post(String path, String idempotencyKey, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Tenant-Id", run);
        if (idempotencyKey != null) {
            headers.set("Idempotency-Key", idempotencyKey);
        }
        return http.postForEntity(path, new HttpEntity<>(body, headers), JsonNode.class);
    }

    protected List<Long> deliveryIds(long tenantId) {
        return jdbc.sql("SELECT id FROM outbox_events WHERE tenant_id = ? ORDER BY id")
                .param(tenantId).query(Long.class).list();
    }

    protected List<String> statuses(long tenantId) {
        return jdbc.sql("SELECT status FROM outbox_events WHERE tenant_id = ?")
                .param(tenantId).query(String.class).list();
    }

    protected List<String> outcomes(long deliveryId) {
        return jdbc.sql("""
                        SELECT outcome FROM delivery_attempts WHERE outbox_event_id = ?
                        ORDER BY replay_number, attempt_number
                        """)
                .param(deliveryId).query(String.class).list();
    }
}
