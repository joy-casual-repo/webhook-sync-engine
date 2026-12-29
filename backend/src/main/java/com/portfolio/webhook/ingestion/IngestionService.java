package com.portfolio.webhook.ingestion;

import com.portfolio.webhook.config.WebhookProperties;
import com.portfolio.webhook.domain.Tenant;
import com.portfolio.webhook.repository.TenantRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Idempotent ingestion. Not transactional itself: when two requests race on one key, the loser's
 * transaction must roll back completely before the winner's rows can be read.
 */
@Service
public class IngestionService {

    private static final int MAX_TRIES = 3;

    private final TenantRepository tenants;
    private final OutboxWriter outbox;
    private final long maxPayloadBytes;

    IngestionService(TenantRepository tenants, OutboxWriter outbox, WebhookProperties properties) {
        this.tenants = tenants;
        this.outbox = outbox;
        this.maxPayloadBytes = properties.ingestion().maxPayloadSize().toBytes();
    }

    public EventReceipt ingest(String tenantSlug, String idempotencyKey, EventRequest request) {
        Tenant tenant = tenants.findBySlugAndActiveTrue(tenantSlug)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown tenant"));

        String payload = request.payload().toString();
        if (payload.getBytes(StandardCharsets.UTF_8).length > maxPayloadBytes) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
                    "Payload exceeds " + maxPayloadBytes + " bytes");
        }
        String requestHash = sha256(request.eventType() + '\n' + payload);

        for (int attempt = 1; ; attempt++) {
            Optional<OutboxWriter.Accepted> existing = outbox.findAccepted(tenant.getId(), idempotencyKey);
            if (existing.isPresent()) {
                return replayReceipt(existing.get(), requestHash);
            }
            try {
                return outbox.fanOut(tenant.getId(), idempotencyKey, requestHash, request.eventType(), payload);
            } catch (DuplicateKeyException | PessimisticLockingFailureException e) {
                // Lost a race on this key. The next pass finds the winner's rows.
                if (attempt == MAX_TRIES) {
                    throw e;
                }
            }
        }
    }

    private static EventReceipt replayReceipt(OutboxWriter.Accepted accepted, String requestHash) {
        if (!accepted.requestHash().equals(requestHash)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Idempotency-Key was already used with a different request");
        }
        return new EventReceipt(accepted.eventId(), accepted.deliveries(), true);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
