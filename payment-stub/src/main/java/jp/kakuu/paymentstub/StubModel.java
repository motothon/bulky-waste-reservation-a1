package jp.kakuu.paymentstub;

import java.time.Instant;

/** スタブ内部の状態と、API の入出力の形。 */
public final class StubModel {

    private StubModel() {
    }

    public enum PaymentStatus { pending, succeeded, failed }

    /** 通知の届け方（別紙4 の起こし方 (3)(4)）。 */
    public enum Delivery { normal, duplicate, delayed }

    /** 返金の返事（別紙4 の起こし方 (5)）。次の 1 回の返金にだけ効く。 */
    public enum RefundBehavior { normal, no_response_applied, no_response_not_applied }

    public enum Outcome { succeeded, failed }

    /** 試験から支払を完了させる指示。 */
    public record CompleteCommand(@jakarta.validation.constraints.NotNull Outcome outcome, Delivery delivery, Integer delaySeconds) {
    }

    public record RefundBehaviorCommand(@jakarta.validation.constraints.NotNull RefundBehavior mode) {
    }

    /** 通知の本文。フィールドの並びは別紙4 の順。 */
    public record WebhookEvent(String eventId, String type, String paymentId, String orderId, long amount, Instant occurredAt) {
    }

    /** 通知を 1 回送った記録（試験・署名の独立検証で使う）。 */
    public record DeliveryAttempt(String eventId, int copy, int attempt, Integer statusCode, String error, Instant sentAt,
            String body, String signature) {
    }
}
