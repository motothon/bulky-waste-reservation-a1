package jp.kakuu.bulkywaste.domain.calendar;

import java.time.Instant;
import java.time.LocalDate;

/** 日次集計の 1 日分の区間。日本時間の 0:00 から翌日 0:00 までの半開区間 [start, end)（依頼書 5.2）。 */
public record SettlementPeriod(LocalDate date, Instant startInclusive, Instant endExclusive) {

    public static SettlementPeriod of(LocalDate date) {
        return new SettlementPeriod(
                date,
                date.atStartOfDay(BusinessTime.ZONE).toInstant(),
                date.plusDays(1).atStartOfDay(BusinessTime.ZONE).toInstant());
    }

    /** その時点が日本時間で何日に入るか。 */
    public static LocalDate dateOf(Instant instant) {
        return LocalDate.ofInstant(instant, BusinessTime.ZONE);
    }

    /** 夜の集計が対象にする「前の日」。 */
    public static SettlementPeriod previousDayOf(Instant now) {
        return of(dateOf(now).minusDays(1));
    }

    public boolean contains(Instant instant) {
        return !instant.isBefore(startInclusive) && instant.isBefore(endExclusive);
    }
}
