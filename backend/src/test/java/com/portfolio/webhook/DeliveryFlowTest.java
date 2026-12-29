package com.portfolio.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.portfolio.webhook.dispatch.HmacSigner;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class DeliveryFlowTest extends IntegrationTest {

    private static final Duration LIMIT = Duration.ofSeconds(20);

    private record Received(Map<String, List<String>> headers, byte[] body) {}

    @Test
    void fansOutAndDeliversTheExactPayloadWithAValidSignature() throws Exception {
        BlockingQueue<Received> received = new LinkedBlockingQueue<>();
        HttpServer receiver = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        receiver.createContext("/", exchange -> {
            received.add(new Received(exchange.getRequestHeaders(), exchange.getRequestBody().readAllBytes()));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        receiver.start();
        try {
            long tenant = createTenant();
            String url = "http://localhost:" + receiver.getAddress().getPort() + "/hook";
            createSubscription(tenant, "a", url);
            createSubscription(tenant, "b", url);
            // Key order and full numeric precision must both survive.
            String payload = "{\"z\":1,\"a\":0.12345678901234567890,\"price\":10.00,\"name\":\"Zoë\"}";

            ResponseEntity<JsonNode> response = sendEvent("k1", payload);

            assertThat(response.getStatusCode().value()).isEqualTo(202);
            assertThat(response.getBody().get("deliveries").asInt()).isEqualTo(2);
            for (int i = 0; i < 2; i++) {
                Received request = received.poll(LIMIT.toSeconds(), TimeUnit.SECONDS);
                assertThat(request).isNotNull();
                assertThat(new String(request.body(), "UTF-8")).isEqualTo(payload);
                assertThat(header(request, "X-event-id")).isEqualTo(response.getBody().get("eventId").asText());
                assertThat(header(request, "X-signature"))
                        .isEqualTo(HmacSigner.sign(SECRET, header(request, "X-timestamp"), request.body()));
            }
            awaitStatuses(tenant, "DELIVERED");
        } finally {
            receiver.stop(0);
        }
    }

    @Test
    void concurrentRequestsWithOneKeyStoreOneEvent() throws Exception {
        long tenant = createTenant();
        createSubscription(tenant, "a", mockUrl(run));
        createSubscription(tenant, "b", mockUrl(run));

        Set<String> eventIds = new HashSet<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<ResponseEntity<JsonNode>>> calls = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                calls.add(() -> sendEvent("same-key", "{\"n\":1}"));
            }
            for (Future<ResponseEntity<JsonNode>> call : pool.invokeAll(calls)) {
                assertThat(call.get().getStatusCode().value()).isEqualTo(202);
                eventIds.add(call.get().getBody().get("eventId").asText());
            }
        }

        assertThat(eventIds).hasSize(1);
        assertThat(deliveryIds(tenant)).hasSize(2);
        assertThat(sendEvent("same-key", "{\"n\":2}").getStatusCode().value()).isEqualTo(422);
    }

    @Test
    void rejectsBadRequests() {
        createTenant();
        assertThat(sendEvent(null, "{}").getStatusCode().value()).isEqualTo(400);
        assertThat(sendEvent("x".repeat(256), "{}").getStatusCode().value()).isEqualTo(400);
        assertThat(post("/api/v1/events", "k", "{\"eventType\":\"\",\"payload\":{}}").getStatusCode().value())
                .isEqualTo(400);
        assertThat(sendEvent("k", "\"" + "x".repeat(300_000) + "\"").getStatusCode().value()).isEqualTo(413);
    }

    @Test
    void permanentFailureGoesStraightToDlqAndReplayDeliversIt() {
        long tenant = createTenant();
        createSubscription(tenant, "a", mockUrl(run));
        chaos(run, 100, 404, 0);
        sendEvent("k1", "{}");
        awaitStatuses(tenant, "DEAD_LETTER");
        long id = deliveryIds(tenant).getFirst();
        assertThat(outcomes(id)).containsExactly("PERMANENT_FAILURE");

        chaos(run, 0, 500, 0);
        assertThat(post("/api/v1/dlq/" + id + "/replay", null, null).getStatusCode().value()).isEqualTo(202);
        awaitStatuses(tenant, "DELIVERED");

        assertThat(outcomes(id)).containsExactly("PERMANENT_FAILURE", "SUCCESS");
        assertThat(post("/api/v1/dlq/" + id + "/replay", null, null).getStatusCode().value()).isEqualTo(409);
        assertThat(post("/api/v1/dlq/999999999/replay", null, null).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void batchReplayRequeuesOnlyTheRequestedDeadLetters() {
        long tenant = createTenant();
        createSubscription(tenant, "a", mockUrl(run));
        chaos(run, 100, 400, 0);
        for (int i = 0; i < 3; i++) {
            sendEvent("k" + i, "{}");
        }
        awaitStatuses(tenant, "DEAD_LETTER");
        List<Long> ids = deliveryIds(tenant);
        chaos(run, 0, 500, 0);

        JsonNode result = post("/api/v1/dlq/replay-batch", null,
                "{\"ids\":[" + ids.get(0) + "," + ids.get(1) + "]}").getBody();

        assertThat(result.get("replayed").asInt()).isEqualTo(2);
        await().atMost(LIMIT).untilAsserted(() -> assertThat(statuses(tenant))
                .containsExactlyInAnyOrder("DELIVERED", "DELIVERED", "DEAD_LETTER"));

        post("/api/v1/dlq/replay-batch", null, null);
        awaitStatuses(tenant, "DELIVERED");
    }

    @Test
    void retryableFailuresAndTimeoutsUseUpTheirAttempts() {
        long tenant = createTenant();
        createSubscription(tenant, "failing", mockUrl(run + "-500"));
        createSubscription(tenant, "slow", mockUrl(run + "-slow"));
        chaos(run + "-500", 100, 500, 0);
        chaos(run + "-slow", 0, 500, 3000);

        sendEvent("k1", "{}");

        awaitStatuses(tenant, "DEAD_LETTER");
        List<Long> ids = deliveryIds(tenant);
        assertThat(outcomes(ids.get(0))).hasSize(3).containsOnly("RETRYABLE_FAILURE");
        assertThat(outcomes(ids.get(1))).hasSize(3).containsOnly("RETRYABLE_FAILURE");
        assertThat(jdbc.sql("SELECT last_error FROM outbox_events WHERE id = ?").param(ids.get(1))
                .query(String.class).single()).contains("Timed out");
    }

    @Test
    void circuitOpensThenRecoversWithoutLosingEvents() {
        long tenant = createTenant();
        long subscription = createSubscription(tenant, "a", mockUrl(run));
        chaos(run, 100, 503, 0);
        for (int i = 0; i < 10; i++) {
            sendEvent("k" + i, "{}");
        }
        await().atMost(LIMIT).until(() -> circuitState(subscription).equals("OPEN"));

        chaos(run, 0, 500, 0);
        await().atMost(LIMIT).untilAsserted(() -> assertThat(statuses(tenant)).doesNotContain(
                "PENDING", "IN_PROGRESS", "RETRY_WAIT"));
        await().atMost(LIMIT).until(() -> circuitState(subscription).equals("CLOSED"));

        // Any that ran out of attempts before the endpoint healed are in the DLQ, not lost.
        assertThat(statuses(tenant)).hasSize(10).contains("DELIVERED");
    }

    @Test
    void dashboardEndpointsReportADelivery() {
        long tenant = createTenant();
        createSubscription(tenant, "a", mockUrl(run));
        sendEvent("k1", "{\"hello\":\"world\"}");
        awaitStatuses(tenant, "DELIVERED");
        long id = deliveryIds(tenant).getFirst();

        JsonNode detail = http.getForObject("/api/v1/deliveries/" + id, JsonNode.class);
        assertThat(detail.get("payload").asText()).isEqualTo("{\"hello\":\"world\"}");
        assertThat(detail.get("delivery").get("createdAt").asText()).endsWith("Z");
        assertThat(detail.get("attempts")).hasSize(1);
        assertThat(http.getForObject("/api/v1/deliveries?limit=200", JsonNode.class).findValuesAsText("id"))
                .contains(Long.toString(id));
        assertThat(http.getForEntity("/api/v1/dlq?limit=0", JsonNode.class).getStatusCode().value()).isEqualTo(400);

        await().atMost(LIMIT).untilAsserted(() -> {
            JsonNode metrics = http.getForObject("/api/v1/metrics/live", JsonNode.class);
            assertThat(metrics.get("series")).hasSize(60);
            assertThat(sum(metrics, "ingested")).isPositive();
            assertThat(sum(metrics, "delivered")).isPositive();
        });
    }

    private static long sum(JsonNode metrics, String field) {
        long total = 0;
        for (JsonNode bucket : metrics.get("series")) {
            total += bucket.get(field).asLong();
        }
        return total;
    }

    private String circuitState(long subscriptionId) {
        for (JsonNode subscription : http.getForObject("/api/v1/subscriptions", JsonNode.class)) {
            if (subscription.get("id").asLong() == subscriptionId) {
                return subscription.get("circuit").get("state").asText();
            }
        }
        throw new AssertionError("Subscription not listed: " + subscriptionId);
    }

    private void awaitStatuses(long tenant, String expected) {
        await().atMost(LIMIT).untilAsserted(
                () -> assertThat(statuses(tenant)).isNotEmpty().containsOnly(expected));
    }

    private static String header(Received request, String name) {
        return request.headers().get(name).getFirst();
    }
}
