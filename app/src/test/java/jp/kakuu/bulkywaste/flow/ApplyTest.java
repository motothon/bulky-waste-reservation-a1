package jp.kakuu.bulkywaste.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Map;
import jp.kakuu.bulkywaste.application.reservation.ReservationService;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation.Reason;
import jp.kakuu.bulkywaste.support.BusinessTest;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** 申し込み（3.1）: 枠・締め切り・受付の範囲・品目の決まりを、申込の処理を通して確かめる。 */
class ApplyTest extends BusinessTest {

    static void rejected(Reason reason, ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(RuleViolation.class, e -> assertThat(e.reason()).isEqualTo(reason));
    }

    @Test
    void 申し込むと支払待ちになり_枠を1件と個数分使い_確認画面のURLを書いたメールが届く() {
        ReservationService.Created c = apply(ASAHI, MAY7, Map.of(CHAIR, 2, CHEST, 1));

        assertThat(status(c.id())).isEqualTo("PENDING_PAYMENT");
        assertThat(slot(1, MAY7)).containsExactly(1, 3);
        assertThat(jdbc.queryForObject("SELECT total_fee_yen FROM reservation WHERE id = ?", Integer.class, c.id()))
                .isEqualTo(2 * 400 + 1200);
        assertThat(c.receptionNo()).matches("BW\\d{6}");
        assertThat(c.token()).hasSize(43);
        settle();
        assertThat(mail.sent).singleElement().satisfies(m -> {
            assertThat(m.to()).isEqualTo("taro@example.jp");
            assertThat(m.body()).contains("/r/" + c.token()).contains(c.receptionNo()).contains("2,000 円");
        });
        assertThat(jdbc.queryForObject("SELECT action FROM audit_log WHERE target_id = ?", String.class, String.valueOf(c.id())))
                .isEqualTo("RESERVATION_CREATED");
    }

    @Test
    void 仮押さえは30分_ただし申込の締め切りを越えない_Q1_Q3() {
        settle();
        clock.setJst("2027-04-28T16:50:00");
        var c = apply(ASAHI, MAY7, Map.of(CHAIR, 1));
        assertThat(jdbc.queryForObject("SELECT hold_expires_at = TIMESTAMPTZ '2027-04-28 17:00:00+09' FROM reservation WHERE id = ?",
                Boolean.class, c.id())).isTrue();
    }

    @Nested
    class 締め切りと受付の範囲 {

        @Test
        void 収集日5月7日の申込は4月28日16時59分59秒まで受け_17時00分00秒からは受けない() {
            settle();
            clock.setJst("2027-04-28T16:59:59");
            apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            settle();
            clock.setJst("2027-04-28T17:00:00");
            rejected(Reason.PAST_APPLICATION_DEADLINE, () -> apply(ASAHI, MAY7, Map.of(CHAIR, 1)));
        }

        @Test
        void 今日から60日目は受け_61日目は受けない_Q10() {
            settle();
            clock.setJst("2027-05-06T10:00:00");
            apply(KAWAKAMI, LocalDate.of(2027, 7, 5), Map.of(CHAIR, 1));                       // 60 日目（月・西）
            rejected(Reason.BEYOND_HORIZON, () -> apply(ASAHI, LocalDate.of(2027, 7, 6), Map.of(CHAIR, 1)));  // 61 日目（火・東）
        }

        @Test
        void 受付は4月1日9時00分から_8時59分は受けない() {
            settle();
            clock.setJst("2027-04-01T08:59:59");
            rejected(Reason.BEFORE_RECEPTION_START, () -> apply(ASAHI, LocalDate.of(2027, 4, 6), Map.of(CHAIR, 1)));
            settle();
            clock.setJst("2027-04-01T09:00:00");
            apply(ASAHI, LocalDate.of(2027, 4, 6), Map.of(CHAIR, 1));
        }

        @Test
        void 収集日は9月30日まで_10月1日以降は受けず_10月になったら新しい申込は受けない_Q9() {
            settle();
            clock.setJst("2027-09-27T10:00:00");
            apply(KAWAKAMI, LocalDate.of(2027, 9, 30), Map.of(CHAIR, 1));
            rejected(Reason.OUTSIDE_TRIAL_PERIOD, () -> apply(ASAHI, LocalDate.of(2027, 10, 1), Map.of(CHAIR, 1)));
            settle();
            clock.setJst("2027-10-01T09:00:00");
            rejected(Reason.OUTSIDE_TRIAL_PERIOD, () -> apply(ASAHI, LocalDate.of(2027, 10, 5), Map.of(CHAIR, 1)));
        }

        @Test
        void 収集の曜日でない日は受けない() {
            rejected(Reason.NOT_COLLECTION_DAY, () -> apply(ASAHI, LocalDate.of(2027, 5, 6), Map.of(CHAIR, 1)));
        }

        @Test
        void 選べる収集日は締め切り前の地区の収集日だけで_枠の残りが付く() {
            settle();
            clock.setJst("2027-04-28T17:00:00");
            var dates = reservations.availableDates(ASAHI);
            assertThat(dates.getFirst().date()).isEqualTo(LocalDate.of(2027, 5, 11));   // 5/7 は締め切り後
            assertThat(dates).allSatisfy(d -> assertThat(d.date().getDayOfWeek().getValue()).isIn(2, 5));
            assertThat(dates.getLast().date()).isBeforeOrEqualTo(LocalDate.of(2027, 6, 27));
            assertThat(dates.getFirst().remainingReservations()).isEqualTo(30);
            assertThat(dates.getFirst().remainingItems()).isEqualTo(60);
        }
    }

    @Nested
    class 枠は30件かつ60個まで_K1 {

        @Test
        void 件数は30件目までは受け_31件目は受けない() {
            for (int i = 0; i < 30; i++) {
                apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            }
            rejected(Reason.SLOT_FULL, () -> apply(ASAHI, MAY7, Map.of(CHAIR, 1)));
            assertThat(slot(1, MAY7)).containsExactly(30, 30);
        }

        @Test
        void 個数は60個ちょうどまでは受け_61個目になる申込は受けない() {
            for (int i = 0; i < 6; i++) {
                apply(ASAHI, MAY7, Map.of(CHAIR, 10));
            }
            rejected(Reason.SLOT_FULL, () -> apply(ASAHI, MAY7, Map.of(CHAIR, 1)));
            assertThat(slot(1, MAY7)).containsExactly(6, 60);
        }

        @Test
        void 電話の代理入力も同じ枠を使い_入れた職員が残る() {
            for (int i = 0; i < 29; i++) {
                apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            }
            var phone = reservations.apply(application(ASAHI, MAY7, Map.of(CHAIR, 1)), staff());
            assertThat(jdbc.queryForObject("SELECT channel || ':' || (created_by_user_id IS NOT NULL) FROM reservation WHERE id = ?",
                    String.class, phone.id())).isEqualTo("PHONE:true");
            rejected(Reason.SLOT_FULL, () -> apply(ASAHI, MAY7, Map.of(CHAIR, 1)));
        }

        @Test
        void 満枠でも別の地区の枠は使える() {
            for (int i = 0; i < 30; i++) {
                apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            }
            apply(KAWAKAMI, LocalDate.of(2027, 5, 10), Map.of(CHAIR, 1));
        }
    }

    @Test
    void 品目の決まり_10個まで_受け付けない4品目_K6() {
        rejected(Reason.TOO_MANY_ITEMS, () -> apply(ASAHI, MAY7, Map.of(CHAIR, 6, CHEST, 5)));
        rejected(Reason.ITEM_NOT_ACCEPTED, () -> apply(ASAHI, MAY7, Map.of(TV, 1)));
        assertThat(slot(1, MAY7)).containsExactly(0, 0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reservation", Integer.class)).isZero();
    }
}
