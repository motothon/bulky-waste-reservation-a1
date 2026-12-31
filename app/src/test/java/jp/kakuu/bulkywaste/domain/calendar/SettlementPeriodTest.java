package jp.kakuu.bulkywaste.domain.calendar;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class SettlementPeriodTest {

    @Test
    void 日本時間の0時00分ちょうどはその日に入る() {
        // 2027-05-07 00:00:00 JST = 2027-05-06T15:00:00Z
        assertThat(SettlementPeriod.dateOf(Instant.parse("2027-05-06T15:00:00Z"))).isEqualTo(LocalDate.of(2027, 5, 7));
    }

    @Test
    void 日本時間の23時59分59秒台はその日に入る() {
        // 2027-05-07 23:59:59.999999 JST = 2027-05-07T14:59:59.999999Z
        assertThat(SettlementPeriod.dateOf(Instant.parse("2027-05-07T14:59:59.999999Z"))).isEqualTo(LocalDate.of(2027, 5, 7));
        assertThat(SettlementPeriod.dateOf(Instant.parse("2027-05-07T15:00:00Z"))).isEqualTo(LocalDate.of(2027, 5, 8));
    }

    @Test
    void 集計の区間は日本時間の0時から24時の半開区間() {
        SettlementPeriod period = SettlementPeriod.of(LocalDate.of(2027, 5, 7));
        assertThat(period.startInclusive()).isEqualTo(Instant.parse("2027-05-06T15:00:00Z"));
        assertThat(period.endExclusive()).isEqualTo(Instant.parse("2027-05-07T15:00:00Z"));
        assertThat(period.contains(Instant.parse("2027-05-06T15:00:00Z"))).isTrue();
        assertThat(period.contains(Instant.parse("2027-05-07T14:59:59.999999Z"))).isTrue();
        assertThat(period.contains(Instant.parse("2027-05-07T15:00:00Z"))).isFalse();
        assertThat(period.contains(Instant.parse("2027-05-06T14:59:59.999999Z"))).isFalse();
    }

    @Test
    void 夜1時の集計は前の日の分を対象にする() {
        // 2027-05-08 01:00 JST に動く集計は 5/7 分
        assertThat(SettlementPeriod.previousDayOf(Instant.parse("2027-05-07T16:00:00Z")).date())
                .isEqualTo(LocalDate.of(2027, 5, 7));
    }
}
