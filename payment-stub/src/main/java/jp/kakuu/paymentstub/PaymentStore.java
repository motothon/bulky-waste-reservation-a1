package jp.kakuu.paymentstub;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import jp.kakuu.paymentstub.PaymentApi.CreatePaymentResponse;
import jp.kakuu.paymentstub.PaymentApi.PaymentView;
import jp.kakuu.paymentstub.PaymentApi.RefundResponse;
import jp.kakuu.paymentstub.StubModel.Delivery;
import jp.kakuu.paymentstub.StubModel.Outcome;
import jp.kakuu.paymentstub.StubModel.PaymentStatus;
import jp.kakuu.paymentstub.StubModel.RefundBehavior;
import jp.kakuu.paymentstub.StubModel.WebhookEvent;
import org.springframework.stereotype.Component;

/** 支払と返金の状態（メモリ上）。1 つの錠で順に処理し、同じ request_id の返金を二重に実行しない。 */
@Component
public class PaymentStore {

    private static final class Payment {
        final String id;
        final String orderId;
        final long amount;
        final java.net.URI returnUrl;
        PaymentStatus status = PaymentStatus.pending;
        long refunded;
        RefundBehavior nextRefund = RefundBehavior.normal;

        Payment(String id, String orderId, long amount, java.net.URI returnUrl) {
            this.id = id;
            this.orderId = orderId;
            this.amount = amount;
            this.returnUrl = returnUrl;
        }
    }

    private record Refund(String refundId, String paymentId, long amount) {
    }

    private record RefundDecision(RefundResponse response, boolean hang) {
    }

    private final Map<String, Payment> payments = new HashMap<>();
    private final Map<String, Refund> refundsByRequestId = new HashMap<>();
    private final StubProperties properties;
    private final WebhookSender webhooks;
    private final Clock clock;

    public PaymentStore(StubProperties properties, WebhookSender webhooks, Clock clock) {
        this.properties = properties;
        this.webhooks = webhooks;
        this.clock = clock;
    }

    public synchronized CreatePaymentResponse create(String orderId, long amount, java.net.URI returnUrl) {
        String id = "pay_" + UUID.randomUUID().toString().replace("-", "");
        payments.put(id, new Payment(id, orderId, amount, returnUrl));
        return new CreatePaymentResponse(id, properties.publicBaseUrl() + "/pay/" + id);
    }

    public synchronized PaymentView view(String paymentId) {
        Payment p = find(paymentId);
        return new PaymentView(p.status.name(), p.amount, p.refunded);
    }

    public synchronized long amountOf(String paymentId) {
        return find(paymentId).amount;
    }

    public synchronized java.net.URI returnUrlOf(String paymentId) {
        return find(paymentId).returnUrl;
    }

    /** 支払を完了させ、決めた届け方で通知を送る。住民が画面を閉じても完了する場合もこれで起こす。 */
    public WebhookEvent complete(String paymentId, Outcome outcome, Delivery delivery, Duration delay) {
        WebhookEvent event;
        synchronized (this) {
            Payment p = find(paymentId);
            if (p.status != PaymentStatus.pending) {
                throw new StubErrors.Conflict("payment is already " + p.status);
            }
            p.status = outcome == Outcome.succeeded ? PaymentStatus.succeeded : PaymentStatus.failed;
            event = new WebhookEvent("evt_" + UUID.randomUUID().toString().replace("-", ""),
                    "payment." + outcome.name(), p.id, p.orderId, p.amount, clock.instant());
        }
        webhooks.deliver(event, delivery, delay);
        return event;
    }

    public synchronized void setNextRefundBehavior(String paymentId, RefundBehavior behavior) {
        find(paymentId).nextRefund = behavior;
    }

    public RefundResponse refund(String paymentId, long amount, String requestId) throws InterruptedException {
        RefundDecision decision = decideRefund(paymentId, amount, requestId);
        if (decision.hang()) {
            // 返事を返さない。呼び出し側は読み取りタイムアウトで「結果不明」になる。
            Thread.sleep(properties.refundHang().toMillis());
            throw new NoResponse();
        }
        return decision.response();
    }

    private synchronized RefundDecision decideRefund(String paymentId, long amount, String requestId) {
        Refund existing = refundsByRequestId.get(requestId);
        if (existing != null) {
            if (!existing.paymentId().equals(paymentId) || existing.amount() != amount) {
                throw new StubErrors.Conflict("request_id was used with different payment_id or amount");
            }
            return new RefundDecision(new RefundResponse(existing.refundId(), "succeeded"), false);
        }
        Payment p = find(paymentId);
        if (p.status != PaymentStatus.succeeded) {
            throw new StubErrors.Unprocessable("payment is not succeeded");
        }
        if (amount > p.amount - p.refunded) {
            throw new StubErrors.Unprocessable("refund exceeds paid amount");
        }
        RefundBehavior behavior = p.nextRefund;
        p.nextRefund = RefundBehavior.normal;
        if (behavior == RefundBehavior.no_response_not_applied) {
            return new RefundDecision(null, true);
        }
        Refund refund = new Refund("re_" + UUID.randomUUID().toString().replace("-", ""), paymentId, amount);
        refundsByRequestId.put(requestId, refund);
        p.refunded += amount;
        return new RefundDecision(new RefundResponse(refund.refundId(), "succeeded"), behavior == RefundBehavior.no_response_applied);
    }

    public synchronized void reset() {
        payments.clear();
        refundsByRequestId.clear();
        webhooks.clearLog();
    }

    private Payment find(String paymentId) {
        Payment p = payments.get(paymentId);
        if (p == null) {
            throw new StubErrors.NotFound("payment not found");
        }
        return p;
    }

    /** 応答を保留したあと、本文を返さずに接続を終える合図。 */
    public static class NoResponse extends RuntimeException {
        public NoResponse() {
            super("no response (simulated)");
        }
    }
}
