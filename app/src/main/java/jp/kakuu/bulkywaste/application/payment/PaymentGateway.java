package jp.kakuu.bulkywaste.application.payment;

import java.util.UUID;

/** 決済会社（別紙4）。カード番号は市の仕組みを通らない（入力は決済会社の画面）。 */
public interface PaymentGateway {

    CreatedPayment create(String orderId, int amountYen, String returnUrl);

    ProviderPayment get(String providerPaymentId);

    /** 返事が無い・5xx は Unknown（同じ request_id で送り直せば二重にならない）。4xx は Rejected。 */
    RefundResult refund(String providerPaymentId, int amountYen, UUID requestId);

    record CreatedPayment(String paymentId, String payUrl) {
    }

    /** @param status pending・succeeded・failed */
    record ProviderPayment(String status, long amount, long refundedAmount) {
    }

    sealed interface RefundResult {

        record Succeeded(String refundId) implements RefundResult {
        }

        record Rejected(int httpStatus, String detail) implements RefundResult {
        }

        record Unknown(String detail) implements RefundResult {
        }
    }

    /** 決済会社につながらない・決まった形で答えない（支払の開始と照会）。 */
    class UnavailableException extends RuntimeException {

        public UnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
