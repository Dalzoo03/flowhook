package dev.flowhook.deliveries;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import dev.flowhook.signing.LocalWebhookKey;
import dev.flowhook.signing.WebhookSignature;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;

@Component
public class LocalWebhookSender {
    private final LocalReceiverPolicy policy;
    private final WebhookSignature signature;
    private final DeliverySigningKeys keys;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).proxy(HttpClient.Builder.NO_PROXY).build();

    public LocalWebhookSender(LocalReceiverPolicy policy,
                              @Value("${flowhook.delivery.signing-key:${FLOWHOOK_SIGNING_KEY:}}") String key, DeliverySigningKeys keys) throws IOException {
        this.keys = keys;
        this.policy = policy;
        this.signature = policy.enabled() ? new WebhookSignature(LocalWebhookKey.load(key), Clock.systemUTC()) : null;
    }

    SendResult send(DeliveryTransactions.Claim claim) {
        long deliveryId = claim.id();
        String url = claim.targetUrl();
        String payload = claim.payload();
        long started = System.nanoTime();
        if (!policy.allows(url)) return result("URL_BLOCKED", null, new Body(new byte[0], false), started, null);
        byte[] body = payload.getBytes(StandardCharsets.UTF_8);
        WebhookSignature.SignedHeaders signed;
        try {
            signed = claim.signingKeyId() == null ? signature.sign(String.valueOf(deliveryId),body) : keys.sign(claim,body);
        } catch (DeliverySigningKeys.KeyUnavailable invalid) {
            return result("KEY_UNAVAILABLE",null,new Body(new byte[0],false),started,null);
        }
        var builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .header("X-FlowHook-Delivery-Id", String.valueOf(deliveryId))
                .header("X-FlowHook-Timestamp", signed.timestamp())
                .header("X-FlowHook-Signature", signed.signature())
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        if (claim.signingKeyId() != null) builder.header("X-FlowHook-Key-Id",claim.signingKeyId().toString());
        var request = builder.build();
        var responseInfo = new AtomicReference<HttpResponse.ResponseInfo>();
        var pending = client.sendAsync(request, info -> {
            responseInfo.set(info);
            return new LimitedBody();
        });
        try {
            var response = pending.get(10, TimeUnit.SECONDS);
            return result(response.statusCode() >= 200 && response.statusCode() < 300 ? "SUCCESS" : "HTTP_ERROR",
                    response.statusCode(), response.body(), started, response.headers().firstValue("Retry-After").orElse(null));
        } catch (TimeoutException exception) {
            pending.cancel(true);
            return failure("TIMEOUT", responseInfo.get(), started);
        } catch (ExecutionException exception) {
            return failure(exception.getCause() instanceof HttpTimeoutException ? "TIMEOUT" : "NETWORK_ERROR", responseInfo.get(), started);
        } catch (InterruptedException exception) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            return failure("UNKNOWN", responseInfo.get(), started);
        }
    }

    private SendResult failure(String outcome, HttpResponse.ResponseInfo info, long started) {
        return result(outcome, info == null ? null : info.statusCode(), new Body(new byte[0], false), started,
                info == null ? null : info.headers().firstValue("Retry-After").orElse(null));
    }

    private SendResult result(String outcome, Integer code, Body body, long started, String retryAfter) {
        return new SendResult(outcome, code, Duration.ofNanos(System.nanoTime() - started).toMillis(), body.bytes(), body.truncated(), retryAfter);
    }

    @PreDestroy void close() { client.shutdownNow(); }

    record SendResult(String outcome, Integer httpStatus, long durationMs, byte[] body, boolean truncated, String retryAfter) { }
    record Body(byte[] bytes, boolean truncated) { }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<Body> {
        private final CompletableFuture<Body> body = new CompletableFuture<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private Flow.Subscription subscription;

        @Override public CompletionStage<Body> getBody() { return body; }
        @Override public void onSubscribe(Flow.Subscription value) { subscription = value; value.request(1); }
        @Override public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                int count = Math.min(buffer.remaining(), 4096 - bytes.size());
                byte[] part = new byte[count];
                buffer.get(part);
                bytes.writeBytes(part);
                if (buffer.hasRemaining()) {
                    subscription.cancel();
                    body.complete(new Body(bytes.toByteArray(), true));
                    return;
                }
            }
            subscription.request(1);
        }
        @Override public void onComplete() { body.complete(new Body(bytes.toByteArray(), false)); }
        @Override public void onError(Throwable error) { body.completeExceptionally(error); }
    }
}
