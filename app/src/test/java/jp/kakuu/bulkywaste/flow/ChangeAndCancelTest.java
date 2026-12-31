package jp.kakuu.bulkywaste.flow;

import static jp.kakuu.bulkywaste.flow.ApplyTest.rejected;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Map;
import jp.kakuu.bulkywaste.application.support.Actor;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation.Reason;
import jp.kakuu.bulkywaste.support.BusinessTest;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** 品目を減らす・収集日を変える・取消・職員の返金（3.2・3.4・4.1・4.2）。 */
class ChangeAndCancelTest extends BusinessTest {

    static final LocalDate MAY11 = LocalDate.of(2027, 5, 11);

    long confirmed(Map<Integer, Integer> items) throws Exception {
        settle();
        clock.setJst("2027-04-20T10:00:00");
        long id = apply(ASAHI, MAY7, items).id();
        pay(id, "succeeded");
        return id;
    }

    @Test
    void 確定後に品目を減らすと差額をカードへ返し_枠の個数がすぐ戻る() throws Exception {
        long id = confirmed(Map.of(CHAIR, 2, CHEST, 1));
        reservations.reduceItems(id, Map.of(CHAIR, 1, CHEST, 0), Actor.resident());
        settle();

        assertThat(jdbc.queryForObject("SELECT total_fee_yen FROM reservation WHERE id = ?", Integer.class, id)).isEqualTo(400);
        assertThat(slot(1, MAY7)).containsExactly(1, 1);
        assertThat(refunds(id)).containsExactly("ITEMS_REDUCED:1600:SUCCEEDED");
        assertThat(mailSubjects()).endsWith("粗大ごみの申し込みを変更しました", "手数料を返金しました");
        settle();
        assertThat(mail.sent.get(mail.sent.size() - 2).body()).contains("返す金額: 1,600 円");
    }

    @Test
    void 締め切りまでに取り消すと全額を返し_枠の件数がすぐ戻る() throws Exception {
        long id = confirmed(Map.of(CHAIR, 3));
        reservations.cancel(id, Actor.resident());
        settle();

        assertThat(status(id)).isEqualTo("CANCELLED");
        assertThat(slot(1, MAY7)).containsExactly(0, 0);
        assertThat(refunds(id)).containsExactly("CANCELLED:1200:SUCCEEDED");
        rejected(Reason.NOT_CHANGEABLE, () -> reservations.cancel(id, Actor.resident()));
        assertThat(refunds(id)).hasSize(1);
    }

    @Test
    void 減らした後に取り消すと残りだけを返し_返金の合計は支払額を超えない() throws Exception {
        long id = confirmed(Map.of(CHAIR, 3));
        reservations.reduceItems(id, Map.of(CHAIR, 1), Actor.resident());
        settle();
        reservations.cancel(id, Actor.resident());
        settle();
        assertThat(refunds(id)).containsExactly("ITEMS_REDUCED:800:SUCCEEDED", "CANCELLED:400:SUCCEEDED");
        assertThat(jdbc.queryForObject("SELECT refund_committed_yen FROM payment", Integer.class)).isEqualTo(1200);
    }

    @Test
    void 支払待ちの取消は返金なしで枠を空ける() {
        long id = apply(ASAHI, MAY7, Map.of(CHAIR, 1)).id();
        reservations.cancel(id, Actor.resident());
        settle();
        assertThat(slot(1, MAY7)).containsExactly(0, 0);
        assertThat(refunds(id)).isEmpty();
    }

    @Nested
    class 変更と取消の締め切りは2開庁日前の17時 {

        @Test
        void 収集日5月7日は4月30日16時59分59秒まで変えられ_17時00分00秒からはできない() throws Exception {
            long id = confirmed(Map.of(CHAIR, 2));
            settle();
            clock.setJst("2027-04-30T16:59:59");
            reservations.reduceItems(id, Map.of(CHAIR, 1), Actor.resident());
            settle();
            clock.setJst("2027-04-30T17:00:00");
            rejected(Reason.PAST_CHANGE_DEADLINE, () -> reservations.cancel(id, Actor.resident()));
            rejected(Reason.PAST_CHANGE_DEADLINE, () -> reservations.changeDate(id, MAY11, staff()));
            assertThat(status(id)).isEqualTo("CONFIRMED");
        }

        @Test
        void 職員の代理の変更も同じ締め切り() throws Exception {
            long id = confirmed(Map.of(CHAIR, 2));
            settle();
            clock.setJst("2027-04-30T17:00:00");
            rejected(Reason.PAST_CHANGE_DEADLINE, () -> reservations.reduceItems(id, Map.of(CHAIR, 1), staff()));
        }
    }

    @Nested
    class 収集日を変える {

        @Test
        void 新しい日に移ると枠も移る() throws Exception {
            long id = confirmed(Map.of(CHAIR, 2));
            reservations.changeDate(id, MAY11, Actor.resident());
            settle();
            assertThat(slot(1, MAY7)).containsExactly(0, 0);
            assertThat(slot(1, MAY11)).containsExactly(1, 2);
        }

        @Test
        void 新しい日が満枠なら元の日のまま残る() throws Exception {
            long id = confirmed(Map.of(CHAIR, 2));
            for (int i = 0; i < 30; i++) {
                apply(ASAHI, MAY11, Map.of(CHAIR, 1));
            }
            rejected(Reason.SLOT_FULL, () -> reservations.changeDate(id, MAY11, Actor.resident()));
            assertThat(jdbc.queryForObject("SELECT collection_date FROM reservation WHERE id = ?", LocalDate.class, id)).isEqualTo(MAY7);
            assertThat(slot(1, MAY7)).containsExactly(1, 2);
            assertThat(slot(1, MAY11)).containsExactly(30, 30);
        }

        @Test
        void 新しい日も申込の締め切り前であること() throws Exception {
            long id = confirmed(Map.of(CHAIR, 1));
            settle();
            clock.setJst("2027-04-28T17:00:00");   // 5/7 の変更締め切り（4/30 17:00）の前・5/7 の申込締め切りの後
            rejected(Reason.PAST_APPLICATION_DEADLINE, () -> reservations.changeDate(id, LocalDate.of(2027, 5, 4), Actor.resident()));
        }
    }

    @Nested
    class 職員の返金_3_4 {

        @Test
        void 締め切りの後でも金額と理由を入れて返せる() throws Exception {
            long id = confirmed(Map.of(CHAIR, 2));
            settle();
            clock.setJst("2027-05-07T15:00:00");
            reservations.staffRefund(id, 800, "市の都合で収集できなかった", staff());
            settle();
            assertThat(refunds(id)).containsExactly("STAFF_DECISION:800:SUCCEEDED");
            settle();
            assertThat(jdbc.queryForObject("SELECT reason_note FROM refund", String.class)).isEqualTo("市の都合で収集できなかった");
        }

        @Test
        void 返した合計が支払額を超える返金は受け付けない() throws Exception {
            long id = confirmed(Map.of(CHAIR, 2));
            reservations.staffRefund(id, 500, "一部", staff());
            settle();
            rejected(Reason.REFUND_EXCEEDS_PAID, () -> reservations.staffRefund(id, 301, "残りを超える", staff()));
            reservations.staffRefund(id, 300, "残り全部", staff());
            settle();
            assertThat(jdbc.queryForObject("SELECT refund_committed_yen FROM payment", Integer.class)).isEqualTo(800);
        }

        @Test
        void 金額0や理由なしは入力の誤り_住民からはできない() throws Exception {
            long id = confirmed(Map.of(CHAIR, 2));
            rejected(Reason.REFUND_AMOUNT_INVALID, () -> reservations.staffRefund(id, 0, "理由", staff()));
            rejected(Reason.REFUND_AMOUNT_INVALID, () -> reservations.staffRefund(id, 100, " ", staff()));
            rejected(Reason.REFUND_AMOUNT_INVALID, () -> reservations.staffRefund(id, 100, "理由", Actor.resident()));
        }
    }

    @Test
    void 操作はだれがいつ何をしたかが監査ログに残る() throws Exception {
        long id = confirmed(Map.of(CHAIR, 2));
        reservations.reduceItems(id, Map.of(CHAIR, 1), staff());
        settle();
        assertThat(jdbc.queryForList("SELECT actor_type || ':' || action FROM audit_log ORDER BY id", String.class))
                .containsSubsequence("RESIDENT:RESERVATION_CREATED", "RESIDENT:PAYMENT_STARTED", "PAYMENT_PROVIDER:PAYMENT_SUCCEEDED",
                        "PAYMENT_PROVIDER:RESERVATION_CONFIRMED", "STAFF:ITEMS_REDUCED", "STAFF:REFUND_REQUESTED",
                        "PAYMENT_PROVIDER:REFUND_SUCCEEDED");
    }
}
