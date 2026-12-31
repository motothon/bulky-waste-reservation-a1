package jp.kakuu.bulkywaste.domain.calendar;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

class CollectionDeadlinesTest {

    private final CollectionDeadlines deadlines = new CollectionDeadlines(new BusinessCalendar(Bessi1.HOLIDAYS));

    private static Instant jst(String localDateTime) {
        return OffsetDateTime.parse(localDateTime + "+09:00").toInstant();
    }

    @Test
    void 別紙1の例_収集日5月7日の申込締切は4月28日17時() {
        assertThat(deadlines.applicationDeadline(LocalDate.of(2027, 5, 7))).isEqualTo(jst("2027-04-28T17:00:00"));
    }

    @Test
    void 別紙1の例_収集日5月7日の変更取消締切は4月30日17時() {
        assertThat(deadlines.changeDeadline(LocalDate.of(2027, 5, 7))).isEqualTo(jst("2027-04-30T17:00:00"));
    }

    @Test
    void 締切の17時00分ちょうどになったら受け付けない() {
        LocalDate collection = LocalDate.of(2027, 5, 7);
        assertThat(deadlines.canApply(jst("2027-04-28T16:59:59.999999999"), collection)).isTrue();
        assertThat(deadlines.canApply(jst("2027-04-28T17:00:00"), collection)).isFalse();
        assertThat(deadlines.canChange(jst("2027-04-30T16:59:59.999999999"), collection)).isTrue();
        assertThat(deadlines.canChange(jst("2027-04-30T17:00:00"), collection)).isFalse();
    }

    @Test
    void 日時は日本時間で判定する_UTCの08時00分は日本時間の17時00分() {
        LocalDate collection = LocalDate.of(2027, 5, 7);
        assertThat(deadlines.canApply(Instant.parse("2027-04-28T07:59:59Z"), collection)).isTrue();
        assertThat(deadlines.canApply(Instant.parse("2027-04-28T08:00:00Z"), collection)).isFalse();
    }
}
