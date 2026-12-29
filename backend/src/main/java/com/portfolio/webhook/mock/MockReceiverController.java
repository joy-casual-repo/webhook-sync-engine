package com.portfolio.webhook.mock;

import jakarta.validation.Valid;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Stands in for the subscribers' servers during demos, with failures and latency on demand. */
@RestController
@RequestMapping("/mock-receiver")
@ConditionalOnProperty("webhook.mock-receiver.enabled")
class MockReceiverController {

    private final ConcurrentMap<String, ChaosConfig> configs = new ConcurrentHashMap<>();

    @GetMapping("/config")
    Collection<ChaosConfig> configs() {
        return configs.values();
    }

    @PostMapping("/config")
    ChaosConfig configure(@Valid @RequestBody ChaosConfig config) {
        configs.put(config.endpoint(), config);
        return config;
    }

    @PostMapping("/webhook")
    ResponseEntity<Map<String, String>> receive(
            @RequestParam(defaultValue = "default") String endpoint, @RequestBody String body)
            throws InterruptedException {
        ChaosConfig config = configs.getOrDefault(endpoint, ChaosConfig.healthy(endpoint));
        if (config.latencyMs() > 0) {
            Thread.sleep(config.latencyMs()); // Cheap here: requests run on virtual threads.
        }
        if (ThreadLocalRandom.current().nextInt(100) < config.failurePercent()) {
            return ResponseEntity.status(config.statusCode()).body(Map.of("error", "chaos"));
        }
        return ResponseEntity.ok(Map.of("status", "received"));
    }
}
