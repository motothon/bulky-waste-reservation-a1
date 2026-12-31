package jp.kakuu.bulkywaste.flow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import jp.kakuu.bulkywaste.support.BusinessTest;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** 支払と決済会社の通知（3.2・別紙4・Q-1・Q-3・Q-4）。通知は署名つきの HTTP で届ける。 */
class PaymentNotificationTest extends BusinessTest {

    @Test
    void 支払が済んだ通知で申込が確定し_確定のメールが届く() throws Exception {
        var c = apply(ASAHI, MAY7, Map.of(CHAIR, 2));
        pay(c.id(), "succeeded");

        assertThat(status(c.id())).isEqualTo("CONFIRMED");
        assertThat(mailSubjects()).containsExactly("粗大ごみの申し込みを受け付けました", "粗大ごみの申し込みが確定しました");
        settle();
        assertThat(mail.sent.getLast().body()).contains(c.receptionNo()).contains("玄関前").contains("800 円");
        assertThat(jdbc.queryForObject("SELECT verified_at IS NOT NULL AND provider_occurred_at IS NOT NULL FROM payment",
                Boolean.class)).isTrue();
    }

    @Test
    void 同じ通知が2回届いても処理は1回で_どちらにも2xxを返す() throws Exception {
        var c = apply(ASAHI, MAY7, Map.of(CHAIR, 1));
        String paymentId = startPayment(c.id());
        provider.complete(paymentId, "succeeded");
        String body = event(paymentId, "payment.succeeded");

        assertThat(deliver(body).getResponse().getStatus()).isEqualTo(200);
        assertThat(deliver(body).getResponse().getContentAsString()).isEqualTo("DUPLICATE");
        assertThat(mailSubjects()).filteredOn(s -> s.contains("確定")).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_event", Integer.class)).isEqualTo(1);
    }

    @Test
    void 支払えなかった通知では確定せず_支払をやり直して確定できる() throws Exception {
        var c = apply(ASAHI, MAY7, Map.of(CHAIR, 1));
        pay(c.id(), "failed");
        assertThat(status(c.id())).isEqualTo("PENDING_PAYMENT");
        pay(c.id(), "succeeded");
        assertThat(status(c.id())).isEqualTo("CONFIRMED");
        assertThat(refunds(c.id())).isEmpty();
    }

    @Nested
    class 遅れて届く通知_Q1_Q3 {

        @Test
        void 仮押さえを空けた後でも締め切り前で枠が残っていれば確定する() throws Exception {
            settle();
            clock.setJst("2027-04-20T10:00:00");
            var c = apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            String paymentId = startPayment(c.id());
            settle();
            clock.setJst("2027-04-20T10:30:00");
            assertThat(reservations.expireDueHolds()).isEqualTo(1);
            assertThat(slot(1, MAY7)).containsExactly(0, 0);

            settle();
            clock.setJst("2027-04-20T12:30:00");
            provider.complete(paymentId, "succeeded");
            deliver(event(paymentId, "payment.succeeded"));

            assertThat(status(c.id())).isEqualTo("CONFIRMED");
            assertThat(slot(1, MAY7)).containsExactly(1, 1);
            assertThat(refunds(c.id())).isEmpty();
        }

        @Test
        void 空けた枠が他の人で埋まった後に届いた入金は全額を返し_枠は30件のまま() throws Exception {
            settle();
            clock.setJst("2027-04-20T10:00:00");
            var late = apply(ASAHI, MAY7, Map.of(CHAIR, 2));
            String paymentId = startPayment(late.id());
            settle();
            clock.setJst("2027-04-20T10:30:00");
            reservations.expireDueHolds();
            settle();
            for (int i = 0; i < 30; i++) {
                apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            }
            settle();
            clock.setJst("2027-04-20T12:30:00");
            provider.complete(paymentId, "succeeded");
            assertThat(deliver(event(paymentId, "payment.succeeded")).getResponse().getStatus()).isEqualTo(200);

            assertThat(status(late.id())).isEqualTo("EXPIRED");
            assertThat(slot(1, MAY7)).containsExactly(30, 30);
            assertThat(refunds(late.id())).containsExactly("SLOT_UNAVAILABLE:800:SUCCEEDED");
            settle();
            assertThat(provider.payments.get(paymentId).refunded).isEqualTo(800);
            assertThat(mailSubjects()).contains("手数料を返金しました");
        }

        @Test
        void 申込の締め切りの後に済んだ入金は確定させず全額を返す() throws Exception {
            settle();
            clock.setJst("2027-04-28T16:45:00");
            var c = apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            String paymentId = startPayment(c.id());
            settle();
            clock.setJst("2027-04-28T17:00:00");
            reservations.expireDueHolds();
            settle();
            clock.setJst("2027-04-28T17:10:00");
            provider.complete(paymentId, "succeeded");
            deliver(event(paymentId, "payment.succeeded"));

            assertThat(status(c.id())).isEqualTo("EXPIRED");
            assertThat(refunds(c.id())).containsExactly("AFTER_DEADLINE:400:SUCCEEDED");
        }

        @Test
        void 期限切れの処理より先に締め切り後の入金が届いても確定させない() throws Exception {
            settle();
            clock.setJst("2027-04-28T16:45:00");
            var c = apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            String paymentId = startPayment(c.id());
            settle();
            clock.setJst("2027-04-28T17:00:01");
            provider.complete(paymentId, "succeeded");
            deliver(event(paymentId, "payment.succeeded"));

            assertThat(status(c.id())).isEqualTo("EXPIRED");
            assertThat(slot(1, MAY7)).containsExactly(0, 0);
            assertThat(refunds(c.id())).containsExactly("AFTER_DEADLINE:400:SUCCEEDED");
        }
    }

    @Nested
    class 支払のやり直しと順番の入れ替わり_Q4 {

        @Test
        void やり直した後に古い支払画面からも払われたら_古い方を全額返し二重に受けない() throws Exception {
            var c = apply(ASAHI, MAY7, Map.of(CHAIR, 3));
            String old = startPayment(c.id());
            String current = pay(c.id(), "succeeded");
            provider.complete(old, "succeeded");
            deliver(event(old, "payment.succeeded"));

            assertThat(status(c.id())).isEqualTo("CONFIRMED");
            assertThat(refunds(c.id())).containsExactly("SUPERSEDED_PAYMENT:1200:SUCCEEDED");
            settle();
            assertThat(provider.payments.get(current).refunded).isZero();
        }

        @Test
        void 支払待ちで品目を減らすと古い金額の支払は無効になり_その入金は全額返す() throws Exception {
            var c = apply(ASAHI, MAY7, Map.of(CHAIR, 3));
            String old = startPayment(c.id());
            reservations.reduceItems(c.id(), Map.of(CHAIR, 2), jp.kakuu.bulkywaste.application.support.Actor.resident());
            settle();
            provider.complete(old, "succeeded");
            deliver(event(old, "payment.succeeded"));
            assertThat(status(c.id())).isEqualTo("PENDING_PAYMENT");
            assertThat(refunds(c.id())).containsExactly("SUPERSEDED_PAYMENT:1200:SUCCEEDED");

            String renewed = pay(c.id(), "succeeded");
            settle();
            assertThat(provider.payments.get(renewed).amount).isEqualTo(800);
            assertThat(status(c.id())).isEqualTo("CONFIRMED");
        }

        @Test
        void failedの通知が届いた後に同じ支払が済んでいたら_決済会社の今の状態で確定する() throws Exception {
            var c = apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            String paymentId = startPayment(c.id());
            String failedEvent = event(paymentId, "payment.failed");
            provider.complete(paymentId, "succeeded");
            deliver(failedEvent);
            deliver(event(paymentId, "payment.succeeded"));

            assertThat(status(c.id())).isEqualTo("CONFIRMED");
            assertThat(jdbc.queryForObject("SELECT status FROM payment", String.class)).isEqualTo("SUCCEEDED");
        }

        @Test
        void 古い支払のfailedが新しい支払のsucceededより後に届いても確定のまま() throws Exception {
            var c = apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            String old = startPayment(c.id());
            pay(c.id(), "succeeded");
            provider.complete(old, "failed");
            deliver(event(old, "payment.failed"));
            assertThat(status(c.id())).isEqualTo("CONFIRMED");
            assertThat(refunds(c.id())).isEmpty();
        }

        @Test
        void 取り消した申込に後から届いた入金は全額を返す() throws Exception {
            var c = apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            String paymentId = startPayment(c.id());
            reservations.cancel(c.id(), jp.kakuu.bulkywaste.application.support.Actor.resident());
            settle();
            provider.complete(paymentId, "succeeded");
            deliver(event(paymentId, "payment.succeeded"));
            assertThat(status(c.id())).isEqualTo("CANCELLED");
            assertThat(refunds(c.id())).containsExactly("CANCELLED:400:SUCCEEDED");
        }
    }

    @Nested
    class 通知の入口の誤りは4xx {

        @Test
        void 署名が合わなければ401で何も記録しない() throws Exception {
            var c = apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            String paymentId = startPayment(c.id());
            provider.complete(paymentId, "succeeded");
            String body = event(paymentId, "payment.succeeded");
            var res = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/webhooks/payment")
                    .contentType("application/json").header("X-Signature", sign(body + " ")).content(body)).andReturn();
            assertThat(res.getResponse().getStatus()).isEqualTo(401);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_event", Integer.class)).isZero();
            assertThat(status(c.id())).isEqualTo("PENDING_PAYMENT");
        }

        @Test
        void 形が違えば400_金額が小数でも400() throws Exception {
            assertThat(deliver("{\"event_id\":\"e1\"}").getResponse().getStatus()).isEqualTo(400);
            assertThat(deliver("not json").getResponse().getStatus()).isEqualTo(400);
            assertThat(deliver("""
                    {"event_id":"e","type":"payment.succeeded","payment_id":"p","order_id":"o","amount":100.5,
                     "occurred_at":"2027-04-20T01:00:00Z"}""")
                    .getResponse().getStatus()).isEqualTo(400);
        }

        @Test
        void 決済会社に照会できなければ503で_送り直された通知で処理する() throws Exception {
            var c = apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            String paymentId = startPayment(c.id());
            provider.complete(paymentId, "succeeded");
            String body = event(paymentId, "payment.succeeded");
            provider.unavailable = true;
            assertThat(deliver(body).getResponse().getStatus()).isEqualTo(503);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_event", Integer.class)).isZero();
            provider.unavailable = false;
            assertThat(deliver(body).getResponse().getStatus()).isEqualTo(200);
            assertThat(status(c.id())).isEqualTo("CONFIRMED");
        }
    }
}
