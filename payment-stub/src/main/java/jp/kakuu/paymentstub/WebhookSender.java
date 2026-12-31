package jp.kakuu.paymentstub;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import jp.kakuu.paymentstub.StubModel.Delivery;
import jp.kakuu.paymentstub.StubModel.DeliveryAttempt;
import jp.kakuu.paymentstub.StubModel.WebhookEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 通知を送る。2xx 以外（接続できない場合を含む）は待ちを 2 倍ずつ延ばして再送する。 */
@Component
public class WebhookSender implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(WebhookSender.class);

    private final StubProperties properties;
    private final JsonMapper json;
    private final Clock clock;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(4);
    private final List<DeliveryAttempt> log = new ArrayList<>();
    /** 試験の状態を消すたびに進める。古い世代の予約済み送信（遅延・再送）は送らずに捨てる。 */
    private final java.util.concurrent.atomic.AtomicLong generation = new java.util.concurrent.atomic.AtomicLong();

    public WebhookSender(StubProperties properties, JsonMapper json, Clock clock) {
        this.properties = properties;
        this.json = json;
        this.clock = clock;
    }

    public void deliver(WebhookEvent event, Delivery delivery, Duration delay) {
        byte[] body = json.writeValueAsBytes(event);
        String signature = Signature.hmacSha256Hex(properties.webhookSecret(), body);
        Duration first = delivery == Delivery.delayed ? delay : Duration.ZERO;
        long gen = generation.get();
        schedule(gen, event.eventId(), 1, 1, body, signature, first);
        if (delivery == Delivery.duplicate) {
            schedule(gen, event.eventId(), 2, 1, body, signature, properties.duplicateGap());
        }
    }

    public synchronized List<DeliveryAttempt> attempts() {
        return List.copyOf(log);
    }

    public synchronized void clearLog() {
        generation.incrementAndGet();
        log.clear();
    }

    private void schedule(long gen, String eventId, int copy, int attempt, byte[] body, String signature, Duration after) {
        scheduler.schedule(() -> send(gen, eventId, copy, attempt, body, signature), after.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void send(long gen, String eventId, int copy, int attempt, byte[] body, String signature) {
        if (gen != generation.get()) {
            return;
        }
        Integer status = null;
        String error = null;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(properties.webhookUrl()))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .header("X-Signature", signature)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                    .build();
            status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (java.io.IOException e) {
            error = e.getClass().getSimpleName() + ": " + e.getMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        synchronized (this) {
            if (gen != generation.get()) {
                return;
            }
            log.add(new DeliveryAttempt(eventId, copy, attempt, status, error, clock.instant(),
                    new String(body, StandardCharsets.UTF_8), signature));
        }
        boolean ok = status != null && status >= 200 && status < 300;
        if (!ok && attempt < properties.webhookMaxAttempts()) {
            Duration wait = properties.webhookRetryDelay().multipliedBy(1L << Math.min(attempt - 1, 16));
            LOG.info("通知 {} を再送します（{} 回目, 応答 {}）", eventId, attempt + 1, status == null ? error : status);
            schedule(gen, eventId, copy, attempt + 1, body, signature, wait);
        }
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
