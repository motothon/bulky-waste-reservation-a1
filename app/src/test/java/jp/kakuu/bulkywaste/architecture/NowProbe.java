package jp.kakuu.bulkywaste.architecture;

import java.time.Clock;
import java.time.Instant;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.Year;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.chrono.Chronology;
import java.time.chrono.IsoChronology;
import java.time.chrono.JapaneseChronology;
import java.time.chrono.JapaneseDate;
import java.util.Calendar;
import java.util.Date;
import java.util.function.Supplier;

/** ArchitectureTest の規則が「今の日時」の直接取得を検出できるかを確かめるための見本（本体では使わない）。 */
@SuppressWarnings("unused")
final class NowProbe {

    static final ZoneId JST = ZoneId.of("Asia/Tokyo");

    /** 規則に引っかかってほしい書き方。 */
    static final class Forbidden {
        Object instantNow() {
            return Instant.now();
        }

        Object localDateNowWithZone() {
            return LocalDate.now(JST);
        }

        Object zonedNowWithZone() {
            return ZonedDateTime.now(JST);
        }

        Supplier<Instant> methodReference() {
            return Instant::now;
        }

        Object yearNow() {
            return Year.now();
        }

        Object instantSourceSystem() {
            return InstantSource.system().instant();
        }

        Object calendarGetInstance() {
            return Calendar.getInstance();
        }

        Object newDate() {
            return new Date();
        }

        Object systemClock() {
            return Clock.system(JST);
        }

        long currentTimeMillis() {
            return System.currentTimeMillis();
        }

        Object japaneseDateNow() {
            return JapaneseDate.now();
        }

        Object japaneseChronologyDateNow() {
            return JapaneseChronology.INSTANCE.dateNow();
        }

        Object isoChronologyDateNowWithZone() {
            return IsoChronology.INSTANCE.dateNow(JST);
        }

        Object chronologyInterfaceDateNow(Chronology chronology) {
            return chronology.dateNow();
        }
    }

    /** 規則に引っかかってはいけない書き方（注入された Clock を使う）。 */
    static final class Allowed {
        Object localDateNowWithClock(Clock clock) {
            return LocalDate.now(clock);
        }

        Object instantFromClock(Clock clock) {
            return clock.instant();
        }

        Object japaneseDateWithClock(Clock clock) {
            return JapaneseDate.now(clock);
        }

        Object chronologyDateNowWithClock(Chronology chronology, Clock clock) {
            return chronology.dateNow(clock);
        }

        Object dateFromEpoch() {
            return new Date(0L);
        }
    }

    private NowProbe() {
    }
}
