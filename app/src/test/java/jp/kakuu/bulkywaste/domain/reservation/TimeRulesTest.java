package jp.kakuu.bulkywaste.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

/** 仮押さえの長さ（Q-1）、業者の収集リストの範囲（3.5）、結果を直せる「当日のうち」（U-13）、返金額。 */
class TimeRulesTest {

    static Instant jst(String local) {
        return OffsetDateTime.parse(local + "+09:00").toInstant();
    }

    @Test
    void 仮押さえは30分で_申込の締め切りを越えない() {
        Instant deadline = jst("2027-04-28T17:00:00");
        assertThat(TimeRules.holdExpiresAt(jst("2027-04-28T10:00:00"), deadline)).isEqualTo(jst("2027-04-28T10:30:00"));
        assertThat(TimeRules.holdExpiresAt(jst("2027-04-28T16:50:00"), deadline)).isEqualTo(deadline);
    }

    @Test
    void 業者の収集リストは今日から7日先までを含み8日先は含まない() {
        LocalDate today = LocalDate.of(2027, 5, 3);
        assertThat(TimeRules.vendorListLastDate(today)).isEqualTo(LocalDate.of(2027, 5, 10));
    }

    @Test
    void 収集の結果は収集日の23時59分まで登録でき_翌日0時からはできない() {
        LocalDate day = LocalDate.of(2027, 5, 7);
        assertThat(TimeRules.canRecordResult(jst("2027-05-07T00:00:00"), day)).isTrue();
        assertThat(TimeRules.canRecordResult(jst("2027-05-07T23:59:59"), day)).isTrue();
        assertThat(TimeRules.canRecordResult(jst("2027-05-08T00:00:00"), day)).isFalse();
        assertThat(TimeRules.canRecordResult(jst("2027-05-06T23:59:59"), day)).isFalse();
    }

    @Test
    void 減らしたときの返金は差額で_返せる残りを超えない() {
        assertThat(TimeRules.reductionRefund(3600, 2400, 3600)).isEqualTo(1200);
        assertThat(TimeRules.reductionRefund(3600, 2400, 500)).isEqualTo(500);
        assertThat(TimeRules.reductionRefund(3600, 2400, 0)).isZero();
    }
}
