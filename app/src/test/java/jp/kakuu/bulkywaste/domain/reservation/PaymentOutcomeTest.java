package jp.kakuu.bulkywaste.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import jp.kakuu.bulkywaste.domain.reservation.PaymentOutcome.Decision;
import org.junit.jupiter.api.Test;

/** 支払済みの通知が届いたときに申込をどうするか（Q-1・Q-3・Q-4）。 */
class PaymentOutcomeTest {

    /** 収集日 5/7（金）の申込の締め切り 4/28（水）17:00。 */
    static final Instant DEADLINE = Instant.parse("2027-04-28T08:00:00Z");
    static final Instant BEFORE = DEADLINE.minusSeconds(1);

    @Test
    void 支払待ちの有効な支払が締め切り前に済んだら確定する() {
        assertThat(PaymentOutcome.decide(ReservationStatus.PENDING_PAYMENT, true, BEFORE, DEADLINE))
                .isEqualTo(new Decision.Confirm());
    }

    @Test
    void 締め切りちょうど以降に済んだ入金は全額を返す_Q3() {
        assertThat(PaymentOutcome.decide(ReservationStatus.PENDING_PAYMENT, true, DEADLINE, DEADLINE))
                .isEqualTo(new Decision.RefundAll(RefundReason.AFTER_DEADLINE));
        assertThat(PaymentOutcome.decide(ReservationStatus.EXPIRED, true, DEADLINE, DEADLINE))
                .isEqualTo(new Decision.RefundAll(RefundReason.AFTER_DEADLINE));
    }

    @Test
    void 仮押さえを空けた後でも締め切り前なら枠が残っていれば確定を試す_Q1() {
        assertThat(PaymentOutcome.decide(ReservationStatus.EXPIRED, true, BEFORE, DEADLINE))
                .isEqualTo(new Decision.ConfirmIfSlotAvailable());
    }

    @Test
    void 有効でない古い支払の入金は状態に関わらず全額を返す_Q4() {
        for (ReservationStatus s : ReservationStatus.values()) {
            assertThat(PaymentOutcome.decide(s, false, BEFORE, DEADLINE))
                    .isEqualTo(new Decision.RefundAll(RefundReason.SUPERSEDED_PAYMENT));
        }
    }

    @Test
    void 取り消した申込に届いた入金は全額を返す() {
        assertThat(PaymentOutcome.decide(ReservationStatus.CANCELLED, true, BEFORE, DEADLINE))
                .isEqualTo(new Decision.RefundAll(RefundReason.CANCELLED));
    }

    @Test
    void 確定済みの申込に届いたもう一つの入金は二重に受けず全額を返す() {
        assertThat(PaymentOutcome.decide(ReservationStatus.CONFIRMED, true, BEFORE, DEADLINE))
                .isEqualTo(new Decision.RefundAll(RefundReason.SUPERSEDED_PAYMENT));
    }

    @Test
    void 状態の表は確定から支払待ちへ戻さない() {
        assertThat(ReservationStatus.CONFIRMED.canMoveTo(ReservationStatus.PENDING_PAYMENT)).isFalse();
        assertThat(ReservationStatus.EXPIRED.canMoveTo(ReservationStatus.CONFIRMED)).isTrue();
        assertThat(ReservationStatus.CANCELLED.canMoveTo(ReservationStatus.CONFIRMED)).isFalse();
        assertThat(ReservationStatus.PENDING_PAYMENT.canMoveTo(ReservationStatus.EXPIRED)).isTrue();
        assertThat(ReservationStatus.EXPIRED.isChangeable()).isFalse();
        assertThat(ReservationStatus.CONFIRMED.isChangeable()).isTrue();
    }
}
