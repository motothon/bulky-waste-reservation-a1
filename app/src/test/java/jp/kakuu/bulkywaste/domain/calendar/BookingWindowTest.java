package jp.kakuu.bulkywaste.domain.calendar;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import jp.kakuu.bulkywaste.domain.calendar.BookingWindow.Rejection;
import org.junit.jupiter.api.Test;

class BookingWindowTest {

    private final BookingWindow window = new BookingWindow(new CollectionDeadlines(new BusinessCalendar(Bessi1.HOLIDAYS)));

    private static Instant jst(String localDateTime) {
        return OffsetDateTime.parse(localDateTime + "+09:00").toInstant();
    }

    @Test
    void 今日から60日目を含み61日目を含まない() {
        LocalDate today = LocalDate.of(2027, 5, 10);
        assertThat(BookingWindow.withinHorizon(today, today.plusDays(60))).isTrue();
        assertThat(BookingWindow.withinHorizon(today, today.plusDays(61))).isFalse();
        assertThat(BookingWindow.withinHorizon(today, today)).isTrue();
        assertThat(BookingWindow.withinHorizon(today, today.minusDays(1))).isFalse();
    }

    @Test
    void 受付開始4月1日9時00分の直前は受け付けず直後は受け付ける() {
        LocalDate firstCollection = LocalDate.of(2027, 4, 6);
        assertThat(window.check(jst("2027-04-01T08:59:59.999999999"), firstCollection, Bessi1.EAST_DAYS))
                .contains(Rejection.BEFORE_RECEPTION_START);
        assertThat(window.check(jst("2027-04-01T09:00:00"), firstCollection, Bessi1.EAST_DAYS)).isEmpty();
    }

    @Test
    void 収集日は9月30日まで_10月1日は受け付けない() {
        Instant now = jst("2027-08-20T10:00:00");
        assertThat(window.check(now, LocalDate.of(2027, 9, 30), Bessi1.WEST_DAYS)).isEmpty();
        // 10/1(金) は東の収集曜日だが試行期間外
        assertThat(window.check(now, LocalDate.of(2027, 10, 1), Bessi1.EAST_DAYS))
                .contains(Rejection.OUTSIDE_TRIAL_PERIOD);
    }

    @Test
    void 試行期間が終わった10月1日以降は新規申込を受け付けない() {
        assertThat(window.check(jst("2027-10-01T00:00:00"), LocalDate.of(2027, 10, 5), Bessi1.EAST_DAYS))
                .contains(Rejection.OUTSIDE_TRIAL_PERIOD);
    }

    @Test
    void 受付初日に60日目の収集日は選べ61日目は選べない() {
        Instant now = jst("2027-04-01T09:00:00");
        // 4/1 + 60日 = 5/31(月) 西
        assertThat(window.check(now, LocalDate.of(2027, 5, 31), Bessi1.WEST_DAYS)).isEmpty();
        // 4/1 + 61日 = 6/1(火) 東
        assertThat(window.check(now, LocalDate.of(2027, 6, 1), Bessi1.EAST_DAYS)).contains(Rejection.BEYOND_HORIZON);
    }

    @Test
    void 地区の収集曜日でない日は受け付けない() {
        Instant now = jst("2027-04-10T10:00:00");
        // 5/7(金) は東の収集日、西の収集日ではない
        assertThat(window.check(now, LocalDate.of(2027, 5, 7), Bessi1.EAST_DAYS)).isEmpty();
        assertThat(window.check(now, LocalDate.of(2027, 5, 7), Bessi1.WEST_DAYS)).contains(Rejection.NOT_COLLECTION_DAY);
    }

    @Test
    void 申込締切を過ぎた収集日は受け付けない() {
        LocalDate collection = LocalDate.of(2027, 5, 7);
        assertThat(window.check(jst("2027-04-28T16:59:59"), collection, Bessi1.EAST_DAYS)).isEmpty();
        assertThat(window.check(jst("2027-04-28T17:00:00"), collection, Bessi1.EAST_DAYS))
                .isEqualTo(Optional.of(Rejection.PAST_DEADLINE));
    }
}
