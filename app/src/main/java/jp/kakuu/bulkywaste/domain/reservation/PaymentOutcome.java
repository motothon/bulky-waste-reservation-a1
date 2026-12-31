package jp.kakuu.bulkywaste.domain.reservation;

import java.time.Instant;

/** 支払済みを確かめたときに申込をどうするか（Q-1・Q-3・Q-4）。二重に受けた入金と、受けられない入金は全額を返す。 */
public final class PaymentOutcome {

    public sealed interface Decision {

        /** 支払待ちの申込を確定する。 */
        record Confirm() implements Decision {
        }

        /** 仮押さえを空けた申込を、枠が残っていれば確定し、無ければ全額を返す（Q-1）。 */
        record ConfirmIfSlotAvailable() implements Decision {
        }

        record RefundAll(RefundReason reason) implements Decision {
        }
    }

    private PaymentOutcome() {
    }

    /**
     * @param currentPayment 申込の有効な支払か（やり直しで古くなった支払は false）
     * @param verifiedAt 市の仕組みが支払済みを確かめた時刻（Q-5 と同じ軸）
     * @param applicationDeadline 収集日の申込の締め切り（3 開庁日前の 17:00）
     */
    public static Decision decide(ReservationStatus status, boolean currentPayment, Instant verifiedAt,
            Instant applicationDeadline) {
        if (!currentPayment) {
            return new Decision.RefundAll(RefundReason.SUPERSEDED_PAYMENT);
        }
        return switch (status) {
            case CANCELLED -> new Decision.RefundAll(RefundReason.CANCELLED);
            case CONFIRMED -> new Decision.RefundAll(RefundReason.SUPERSEDED_PAYMENT);
            case PENDING_PAYMENT, EXPIRED -> {
                if (!verifiedAt.isBefore(applicationDeadline)) {
                    yield new Decision.RefundAll(RefundReason.AFTER_DEADLINE);
                }
                yield status == ReservationStatus.PENDING_PAYMENT ? new Decision.Confirm() : new Decision.ConfirmIfSlotAvailable();
            }
        };
    }
}
