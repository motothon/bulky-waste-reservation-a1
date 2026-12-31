package jp.kakuu.bulkywaste.domain.calendar;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Set;

/** 開庁日（土曜・日曜・祝日を除く日）の数え方（依頼書 4.3）。 */
public final class BusinessCalendar {

    private final Set<LocalDate> holidays;

    public BusinessCalendar(Set<LocalDate> holidays) {
        this.holidays = Set.copyOf(holidays);
    }

    public boolean isBusinessDay(LocalDate date) {
        DayOfWeek dow = date.getDayOfWeek();
        return dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY && !holidays.contains(date);
    }

    /** {@code date} より前で、{@code n} 番目の開庁日を返す（{@code date} 自身は数えない）。 */
    public LocalDate businessDaysBefore(LocalDate date, int n) {
        if (n <= 0) {
            throw new IllegalArgumentException("n must be positive: " + n);
        }
        LocalDate cursor = date;
        int found = 0;
        while (found < n) {
            cursor = cursor.minusDays(1);
            if (isBusinessDay(cursor)) {
                found++;
            }
        }
        return cursor;
    }
}
