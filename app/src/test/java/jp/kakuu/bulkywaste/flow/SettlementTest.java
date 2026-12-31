package jp.kakuu.bulkywaste.flow;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;
import jp.kakuu.bulkywaste.application.settlement.SettlementService;
import jp.kakuu.bulkywaste.application.support.Actor;
import jp.kakuu.bulkywaste.support.BusinessTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 夜の集計と会計課へ渡す CSV（5.2・別紙3・K-5・Q-5・Q-8）。 */
class SettlementTest extends BusinessTest {

    @Autowired
    SettlementService settlements;

    static final LocalDate APR20 = LocalDate.of(2027, 4, 20);

    String csv(LocalDate d) {
        return new String(settlements.csv(d), StandardCharsets.UTF_8);
    }

    /** 4/20 に東で 1200 円を受け、400 円を 2 回返す。西は何も無い。 */
    void dayOfTransactions() throws Exception {
        settle();
        clock.setJst("2027-04-20T10:00:00");
        long id = apply(ASAHI, MAY7, Map.of(CHAIR, 3)).id();
        pay(id, "succeeded");
        reservations.reduceItems(id, Map.of(CHAIR, 2), Actor.resident());
        settle();
        reservations.reduceItems(id, Map.of(CHAIR, 1), Actor.resident());
        settle();
    }

    @Test
    void 地区ごとに入金と返金を取引の数で数え_無い地区も0の行を出す() throws Exception {
        dayOfTransactions();
        settle();
        clock.setJst("2027-04-21T01:00:00");
        settlements.runDue();
        settle();

        assertThat(csv(APR20)).isEqualTo("""
                日付,地区,入金件数,入金額,返金件数,返金額,差引額
                2027-04-20,東,1,1200,2,800,400
                2027-04-20,西,0,0,0,0,0
                """);
    }

    @Test
    void 同じ日の集計を2回動かしても金額は二重にならない() throws Exception {
        dayOfTransactions();
        settle();
        clock.setJst("2027-04-21T01:00:00");
        settlements.runDue();
        settle();
        String first = csv(APR20);
        settlements.generate(APR20, clock.instant());
        settle();
        settlements.runDue();
        settle();
        assertThat(csv(APR20)).isEqualTo(first);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_settlement WHERE settlement_date = ?", Integer.class, APR20))
                .isEqualTo(2);
    }

    @Test
    void 動かなかった日の分も次に動いたときに作る() {
        settle();
        clock.setJst("2027-04-05T01:00:00");
        assertThat(settlements.runDue()).containsExactly(
                LocalDate.of(2027, 4, 1), LocalDate.of(2027, 4, 2), LocalDate.of(2027, 4, 3), LocalDate.of(2027, 4, 4));
        settle();
        clock.setJst("2027-04-07T09:00:00");
        assertThat(settlements.runDue()).containsExactly(LocalDate.of(2027, 4, 5), LocalDate.of(2027, 4, 6));
    }

    @Test
    void 毎日1時を過ぎるまで前の日の分は作らない() {
        settle();
        clock.setJst("2027-04-03T00:59:59");
        assertThat(settlements.runDue()).containsExactly(LocalDate.of(2027, 4, 1));
        settle();
        clock.setJst("2027-04-03T01:00:00");
        assertThat(settlements.runDue()).containsExactly(LocalDate.of(2027, 4, 2));
    }

    @Test
    void 入金は市が支払済みを確かめた日に入れる_23時59分59秒はその日_0時00分は翌日_Q5() throws Exception {
        settle();
        clock.setJst("2027-04-20T23:50:00");
        long a = apply(ASAHI, MAY7, Map.of(CHAIR, 1)).id();
        long b = apply(KAWAKAMI, LocalDate.of(2027, 5, 10), Map.of(CHEST, 1)).id();
        String pa = startPayment(a);
        String pb = startPayment(b);
        provider.complete(pa, "succeeded");
        provider.complete(pb, "succeeded");
        settle();
        clock.setJst("2027-04-20T23:59:59");
        deliver(event(pa, "payment.succeeded"));
        settle();
        clock.setJst("2027-04-21T00:00:00");
        deliver(event(pb, "payment.succeeded"));
        settle();
        clock.setJst("2027-04-22T01:00:00");
        settlements.runDue();
        settle();

        assertThat(csv(APR20)).contains("2027-04-20,東,1,400,0,0,400").contains("2027-04-20,西,0,0,0,0,0");
        assertThat(csv(LocalDate.of(2027, 4, 21))).contains("2027-04-21,東,0,0,0,0,0").contains("2027-04-21,西,1,1200,0,0,1200");
    }

    @Test
    void 返金は返金済みを確かめた日に入れる() throws Exception {
        settle();
        clock.setJst("2027-04-20T10:00:00");
        long id = apply(ASAHI, MAY7, Map.of(CHAIR, 1)).id();
        pay(id, "succeeded");
        provider.nextRefunds.add(jp.kakuu.bulkywaste.support.TestDoubles.FakePaymentProvider.RefundMode.NO_RESPONSE_NOT_APPLIED);
        settle();
        clock.setJst("2027-04-20T23:59:00");
        reservations.cancel(id, Actor.resident());
        settle();
        clock.setJst("2027-04-21T00:00:30");
        applicationRetry();
        settle();
        clock.setJst("2027-04-22T01:00:00");
        settlements.runDue();
        settle();
        assertThat(csv(APR20)).contains("2027-04-20,東,1,400,0,0,400");
        assertThat(csv(LocalDate.of(2027, 4, 21))).contains("2027-04-21,東,0,0,1,400,-400");
    }

    @Autowired
    jp.kakuu.bulkywaste.application.refund.RefundService refundService;

    void applicationRetry() {
        refundService.retryPending();
        settle();
    }
}
