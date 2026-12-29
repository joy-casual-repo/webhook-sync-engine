package com.portfolio.webhook.dispatch;

import com.portfolio.webhook.config.WebhookProperties;
import com.portfolio.webhook.domain.AttemptOutcome;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.stereotype.Component;

/** Sends one signed POST and classifies what happened. */
@Component
class WebhookClient {

    private static final int SNIPPET_BYTES = 1000;

    private final HttpClient http;
    private final Duration requestTimeout;

    WebhookClient(HttpClient http, WebhookProperties properties) {
        this.http = http;
        this.requestTimeout = properties.http().requestTimeout();
    }

    AttemptResult send(ClaimedDelivery delivery) throws InterruptedException {
        long start = System.nanoTime();
        HttpRequest request;
        try {
            request = buildRequest(delivery);
        } catch (IllegalArgumentException e) {
            return failure(AttemptOutcome.PERMANENT_FAILURE, "Invalid target URL", start);
        }

        CompletableFuture<HttpResponse<String>> exchange =
                http.sendAsync(request, info -> new SnippetSubscriber());
        try {
            // HttpRequest.timeout() stops counting once headers arrive, so a receiver that stalls
            // mid-body could hold this worker past its lease. This bounds the whole exchange.
            HttpResponse<String> response = exchange.get(requestTimeout.toMillis(), TimeUnit.MILLISECONDS);
            return new AttemptResult(
                    classify(response.statusCode()),
                    response.statusCode(),
                    response.statusCode() / 100 == 2 ? null : "HTTP " + response.statusCode(),
                    response.body(),
                    elapsedMs(start),
                    retryAfter(response));
        } catch (TimeoutException e) {
            return failure(AttemptOutcome.RETRYABLE_FAILURE,
                    "Timed out after " + requestTimeout.toMillis() + " ms", start);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            String message = cause.getMessage() == null ? "" : ": " + cause.getMessage();
            return failure(AttemptOutcome.RETRYABLE_FAILURE, cause.getClass().getSimpleName() + message, start);
        } finally {
            exchange.cancel(true); // No effect once complete; otherwise closes the connection.
        }
    }

    static AttemptOutcome classify(int status) {
        if (status >= 200 && status < 300) {
            return AttemptOutcome.SUCCESS;
        }
        return status == 408 || status == 429 || status >= 500
                ? AttemptOutcome.RETRYABLE_FAILURE
                : AttemptOutcome.PERMANENT_FAILURE;
    }

    private HttpRequest buildRequest(ClaimedDelivery delivery) {
        byte[] body = delivery.payload().getBytes(StandardCharsets.UTF_8);
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        return HttpRequest.newBuilder(URI.create(delivery.targetUrl()))
                .header("Content-Type", "application/json")
                .header("X-Event-Id", delivery.eventId())
                .header("X-Event-Type", delivery.eventType())
                .header("X-Timestamp", timestamp)
                .header("X-Signature", HmacSigner.sign(delivery.signingSecret(), timestamp, body))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
    }

    /** Only the delta-seconds form; the HTTP-date form falls back to normal backoff. */
    private static Duration retryAfter(HttpResponse<?> response) {
        return response.headers().firstValue("Retry-After")
                .filter(value -> value.matches("\\d{1,9}"))
                .map(value -> Duration.ofSeconds(Long.parseLong(value)))
                .orElse(null);
    }

    private static AttemptResult failure(AttemptOutcome outcome, String error, long start) {
        return new AttemptResult(outcome, null, error, null, elapsedMs(start), null);
    }

    private static int elapsedMs(long start) {
        return (int) ((System.nanoTime() - start) / 1_000_000);
    }

    /** Keeps the first bytes and drops the rest, so a huge response cannot exhaust memory. */
    private static final class SnippetSubscriber implements HttpResponse.BodySubscriber<String> {

        private final CompletableFuture<String> result = new CompletableFuture<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private Flow.Subscription subscription;

        @Override
        public CompletionStage<String> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                byte[] chunk = new byte[Math.min(buffer.remaining(), SNIPPET_BYTES - bytes.size())];
                buffer.get(chunk);
                bytes.writeBytes(chunk);
            }
            if (bytes.size() >= SNIPPET_BYTES) {
                subscription.cancel();
                onComplete();
            } else {
                subscription.request(1);
            }
        }

        @Override
        public void onError(Throwable error) {
            result.completeExceptionally(error);
        }

        @Override
        public void onComplete() {
            result.complete(bytes.toString(StandardCharsets.UTF_8));
        }
    }
}
