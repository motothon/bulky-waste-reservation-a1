package jp.kakuu.bulkywaste.web.webhook;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import jp.kakuu.bulkywaste.application.payment.PaymentEvents;
import jp.kakuu.bulkywaste.application.payment.PaymentGateway;
import jp.kakuu.bulkywaste.application.support.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 決済会社からの支払の結果の通知（別紙4）。本文のバイト列の HMAC-SHA256 を X-Signature と突き合わせ、合わなければ 401。
 * 形が違えば 400、知らない支払なら 404、決済会社に照会できなければ 503（決済会社が送り直す）。処理済みの通知も 200。
 */
@RestController
public class PaymentWebhookController {

    private static final Logger LOG = LoggerFactory.getLogger(PaymentWebhookController.class);
    private static final Set<String> TYPES = Set.of("payment.succeeded", "payment.failed");

    private final PaymentEvents events;
    private final JsonMapper json;
    private final byte[] secret;

    public PaymentWebhookController(PaymentEvents events, JsonMapper json, @Value("${app.payment.webhook-secret:}") String secret) {
        this.events = events;
        this.json = json;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        if (secret.isEmpty()) {
            LOG.warn("PAYMENT_WEBHOOK_SECRET が未設定のため、決済会社の通知をすべて拒否します");
        }
    }

    @PostMapping("/webhooks/payment")
    ResponseEntity<String> receive(@RequestBody(required = false) byte[] body,
            @RequestHeader(name = "X-Signature", required = false) String signature) {
        if (body == null || !signatureMatches(body, signature)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("invalid signature");
        }
        PaymentEvents.Event event;
        try {
            event = parse(body);
        } catch (IllegalArgumentException | JacksonException | DateTimeParseException e) {
            return ResponseEntity.badRequest().body("invalid event: " + e.getMessage());
        }
        try {
            return ResponseEntity.ok(events.handle(event).name());
        } catch (NotFoundException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("unknown payment");
        } catch (PaymentGateway.UnavailableException e) {
            LOG.warn("通知 {} の支払を決済会社に照会できない: {}", event.eventId(), e.getMessage());
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("provider unavailable");
        }
    }

    boolean signatureMatches(byte[] body, String signature) {
        if (secret.length == 0 || signature == null) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            byte[] expected = HexFormat.of().formatHex(mac.doFinal(body)).getBytes(StandardCharsets.US_ASCII);
            return MessageDigest.isEqual(expected, signature.strip().toLowerCase(java.util.Locale.ROOT)
                    .getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    private PaymentEvents.Event parse(byte[] body) {
        JsonNode n = json.readTree(body);
        String type = text(n, "type");
        if (!TYPES.contains(type)) {
            throw new IllegalArgumentException("type");
        }
        JsonNode amount = n.get("amount");
        if (amount == null || !amount.isIntegralNumber() || amount.asLong() < 0) {
            throw new IllegalArgumentException("amount");
        }
        Instant occurredAt = OffsetDateTime.parse(text(n, "occurred_at")).toInstant();
        return new PaymentEvents.Event(text(n, "event_id"), type, text(n, "payment_id"), text(n, "order_id"), amount.asLong(),
                occurredAt, new String(body, StandardCharsets.UTF_8));
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        if (v == null || !v.isString() || v.asString().isBlank() || v.asString().length() > 200) {
            throw new IllegalArgumentException(field);
        }
        return v.asString();
    }
}
