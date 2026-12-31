package jp.kakuu.paymentstub;

import jakarta.validation.Valid;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import jp.kakuu.paymentstub.StubModel.CompleteCommand;
import jp.kakuu.paymentstub.StubModel.Delivery;
import jp.kakuu.paymentstub.StubModel.DeliveryAttempt;
import jp.kakuu.paymentstub.StubModel.RefundBehaviorCommand;
import jp.kakuu.paymentstub.StubModel.WebhookEvent;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 試験から起こし方を選ぶための口（本物の決済会社には無い）。 */
@RestController
public class TestControlApi {

    private final PaymentStore store;
    private final WebhookSender webhooks;

    public TestControlApi(PaymentStore store, WebhookSender webhooks) {
        this.store = store;
        this.webhooks = webhooks;
    }

    /** (1) 成功 (2) 失敗 を、(3) 2 回届く (4) 遅れて届く の届け方と組み合わせて起こす。 */
    @PostMapping("/_test/payments/{paymentId}/complete")
    public WebhookEvent complete(@PathVariable String paymentId, @Valid @RequestBody CompleteCommand command) {
        Delivery delivery = command.delivery() == null ? Delivery.normal : command.delivery();
        int delaySeconds = command.delaySeconds() == null ? 0 : command.delaySeconds();
        if (delaySeconds < 0 || delaySeconds > 6 * 60 * 60) {
            throw new StubErrors.Unprocessable("delay_seconds must be between 0 and 21600");
        }
        return store.complete(paymentId, command.outcome(), delivery, Duration.ofSeconds(delaySeconds));
    }

    /** (5) 次の 1 回の返金で返事を返さない。返金を済ませるか（applied）済ませないか（not_applied）を選ぶ。 */
    @PutMapping("/_test/payments/{paymentId}/refund-behavior")
    public Map<String, String> refundBehavior(@PathVariable String paymentId, @Valid @RequestBody RefundBehaviorCommand command) {
        store.setNextRefundBehavior(paymentId, command.mode());
        return Map.of("payment_id", paymentId, "mode", command.mode().name());
    }

    @GetMapping("/_test/webhook-deliveries")
    public List<DeliveryAttempt> deliveries() {
        return webhooks.attempts();
    }

    /** 最後に送った通知の本文をそのままのバイト列で返し、付けた署名を X-Signature に載せる（署名の独立検証用）。 */
    @GetMapping("/_test/webhook-deliveries/last/raw")
    public ResponseEntity<byte[]> lastRaw() {
        List<DeliveryAttempt> attempts = webhooks.attempts();
        if (attempts.isEmpty()) {
            throw new StubErrors.NotFound("no webhook has been sent");
        }
        DeliveryAttempt last = attempts.getLast();
        return ResponseEntity.ok()
                .header("Content-Type", "application/json")
                .header("X-Signature", last.signature())
                .body(last.body().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @DeleteMapping("/_test/state")
    public ResponseEntity<Void> reset() {
        store.reset();
        return ResponseEntity.noContent().build();
    }
}
