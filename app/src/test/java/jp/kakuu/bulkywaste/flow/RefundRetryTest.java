package jp.kakuu.bulkywaste.flow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import jp.kakuu.bulkywaste.application.refund.RefundService;
import jp.kakuu.bulkywaste.application.support.Actor;
import jp.kakuu.bulkywaste.support.BusinessTest;
import jp.kakuu.bulkywaste.support.TestDoubles.FakePaymentProvider.RefundMode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 返金の返事が返らないとき（別紙4・Q-6）: 取消はすぐ確定し、同じ request_id で送り直し、済んだと分かってからメールを送る。 */
class RefundRetryTest extends BusinessTest {

    @Autowired
    RefundService refundService;

    long cancelledWith(RefundMode mode) throws Exception {
        settle();
        clock.setJst("2027-04-20T10:00:00");
        long id = apply(ASAHI, MAY7, Map.of(CHAIR, 2)).id();
        pay(id, "succeeded");
        provider.nextRefunds.add(mode);
        reservations.cancel(id, Actor.resident());
        settle();
        return id;
    }

    long refunded() {
        return provider.payments.values().iterator().next().refunded;
    }

    @Test
    void 返事が無く実は済んでいた返金は_送り直しても二重にならず_済んだ後にだけ返金のメールを送る() throws Exception {
        long id = cancelledWith(RefundMode.NO_RESPONSE_APPLIED);
        assertThat(status(id)).isEqualTo("CANCELLED");
        assertThat(slot(1, MAY7)).containsExactly(0, 0);
        assertThat(refunds(id)).containsExactly("CANCELLED:800:REQUESTED");
        assertThat(mailSubjects()).doesNotContain("手数料を返金しました");

        refundService.retryPending();
        settle();
        refundService.retryPending();
        settle();

        assertThat(refunds(id)).containsExactly("CANCELLED:800:SUCCEEDED");
        settle();
        assertThat(refunded()).isEqualTo(800);
        settle();
        assertThat(provider.refundCalls).hasSize(2).allMatch(provider.refundCalls.getFirst()::equals);
        assertThat(mailSubjects()).filteredOn("手数料を返金しました"::equals).hasSize(1);
    }

    @Test
    void 返事が無く済んでいなかった返金は送り直しで1回だけ済む() throws Exception {
        long id = cancelledWith(RefundMode.NO_RESPONSE_NOT_APPLIED);
        settle();
        assertThat(refunded()).isZero();
        refundService.retryPending();
        settle();
        assertThat(refunds(id)).containsExactly("CANCELLED:800:SUCCEEDED");
        settle();
        assertThat(refunded()).isEqualTo(800);
    }

    @Test
    void 決済会社に断られた返金は失敗として残し_職員の確認の印を付ける() throws Exception {
        long id = cancelledWith(RefundMode.REJECT_422);
        assertThat(refunds(id)).containsExactly("CANCELLED:800:FAILED");
        settle();
        assertThat(jdbc.queryForObject("SELECT needs_attention FROM refund", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("SELECT refund_committed_yen FROM payment", Integer.class)).isZero();
        refundService.retryPending();
        settle();
        settle();
        assertThat(provider.refundCalls).hasSize(1);
    }

    @Test
    void 何度送っても確かめられない返金は5回目で職員の確認の印を付け_送り直しは続ける() throws Exception {
        long id = cancelledWith(RefundMode.NO_RESPONSE_NOT_APPLIED);
        for (int i = 0; i < 3; i++) {
            provider.nextRefunds.add(RefundMode.NO_RESPONSE_NOT_APPLIED);
            refundService.retryPending();
            settle();
        }
        settle();
        assertThat(jdbc.queryForObject("SELECT attempt_count || ':' || needs_attention FROM refund", String.class)).isEqualTo("4:false");
        provider.nextRefunds.add(RefundMode.NO_RESPONSE_NOT_APPLIED);
        refundService.retryPending();
        settle();
        settle();
        assertThat(jdbc.queryForObject("SELECT attempt_count || ':' || needs_attention FROM refund", String.class)).isEqualTo("5:true");
        refundService.retryPending();
        settle();
        assertThat(refunds(id)).containsExactly("CANCELLED:800:SUCCEEDED");
    }
}
