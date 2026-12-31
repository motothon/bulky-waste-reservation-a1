package jp.kakuu.bulkywaste.domain.calendar;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Set;

/** 依頼書 別紙1 の表から書き起こした期待値（試験だけで使う）。 */
final class Bessi1 {

    /** 祝日（2027年4月から9月）。 */
    static final Set<LocalDate> HOLIDAYS = Set.of(
            LocalDate.of(2027, 4, 29),
            LocalDate.of(2027, 5, 3),
            LocalDate.of(2027, 5, 4),
            LocalDate.of(2027, 5, 5),
            LocalDate.of(2027, 7, 19),
            LocalDate.of(2027, 8, 11),
            LocalDate.of(2027, 9, 20),
            LocalDate.of(2027, 9, 23));

    /** 東: 火曜、金曜。 */
    static final Set<DayOfWeek> EAST_DAYS = Set.of(DayOfWeek.TUESDAY, DayOfWeek.FRIDAY);

    /** 西: 月曜、木曜。 */
    static final Set<DayOfWeek> WEST_DAYS = Set.of(DayOfWeek.MONDAY, DayOfWeek.THURSDAY);

    private Bessi1() {
    }
}
