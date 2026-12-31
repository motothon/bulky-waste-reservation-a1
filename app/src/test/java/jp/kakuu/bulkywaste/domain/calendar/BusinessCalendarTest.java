package jp.kakuu.bulkywaste.domain.calendar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BusinessCalendarTest {

    private final BusinessCalendar calendar = new BusinessCalendar(Bessi1.HOLIDAYS);

    @ParameterizedTest(name = "{0} は開庁日か → {1}")
    @CsvSource({
        "2027-04-28, true",   // 水曜
        "2027-04-29, false",  // 祝日（木）
        "2027-05-01, false",  // 土曜
        "2027-05-02, false",  // 日曜
        "2027-05-03, false",  // 祝日（月）
        "2027-05-06, true",   // 連休明けの木曜
        "2027-09-23, false",  // 祝日（木）
        "2027-09-24, true"    // 金曜
    })
    void 土日と別紙1の祝日は開庁日に数えない(LocalDate date, boolean expected) {
        assertThat(calendar.isBusinessDay(date)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} の {1} 開庁日前 → {2}")
    @CsvSource({
        // 別紙1 の締め切りの例: 5/7(金) の 3 開庁日前は 4/28(水)、2 開庁日前は 4/30(金)
        "2027-05-07, 3, 2027-04-28",
        "2027-05-07, 2, 2027-04-30",
        "2027-05-07, 1, 2027-05-06",
        // 月曜の 1 開庁日前は前の金曜（土日をまたぐ）
        "2027-05-10, 1, 2027-05-07",
        // 祝日 7/19(月) をまたぐ: 7/20(火) の 1 開庁日前は 7/16(金)
        "2027-07-20, 1, 2027-07-16",
        // 祝日 9/20(月)・9/23(木) と土日をまたぐ: 9/24(金) の 3 開庁日前は 9/22(水)→9/21(火)→9/17(金)
        "2027-09-24, 3, 2027-09-17",
        // 最初の収集日 4/6(火) の 3 開庁日前は受付開始日の 4/1(木)
        "2027-04-06, 3, 2027-04-01",
        // 収集日自体が休みの日でも数え方は同じ（祝日の 5/4(火) の 2 開庁日前は 4/28(水)）
        "2027-05-04, 2, 2027-04-28"
    })
    void 開庁日を数えてさかのぼる(LocalDate date, int n, LocalDate expected) {
        assertThat(calendar.businessDaysBefore(date, n)).isEqualTo(expected);
    }

    @Test
    void ゼロ以下の日数は受け付けない() {
        assertThatThrownBy(() -> calendar.businessDaysBefore(LocalDate.of(2027, 5, 7), 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
