package jp.kakuu.bulkywaste.domain.calendar;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;

/** 新規申込で選べる収集日の判定（依頼書 1 章・3.1、Q-9・Q-10）。 */
public final class BookingWindow {

    /** 受付開始: 2027-04-01 09:00（日本時間）。 */
    public static final Instant RECEPTION_START =
            LocalDateTime.of(2027, 4, 1, 9, 0).atZone(BusinessTime.ZONE).toInstant();

    /** 試行期間の最後の収集日。これより後の収集日と、翌日以降の新規申込は受け付けない。 */
    public static final LocalDate LAST_COLLECTION_DATE = LocalDate.of(2027, 9, 30);

    /** 今日から何日先まで選べるか（60 日目を含む）。 */
    public static final int HORIZON_DAYS = 60;

    /** 申込を受け付けない理由。判定の順に並べる。 */
    public enum Rejection {
        BEFORE_RECEPTION_START,
        OUTSIDE_TRIAL_PERIOD,
        NOT_COLLECTION_DAY,
        BEYOND_HORIZON,
        PAST_DEADLINE
    }

    private final CollectionDeadlines deadlines;

    public BookingWindow(CollectionDeadlines deadlines) {
        this.deadlines = deadlines;
    }

    public Optional<Rejection> check(Instant now, LocalDate collectionDate, Set<DayOfWeek> collectionWeekdays) {
        LocalDate today = LocalDate.ofInstant(now, BusinessTime.ZONE);
        if (now.isBefore(RECEPTION_START)) {
            return Optional.of(Rejection.BEFORE_RECEPTION_START);
        }
        if (today.isAfter(LAST_COLLECTION_DATE) || collectionDate.isAfter(LAST_COLLECTION_DATE)) {
            return Optional.of(Rejection.OUTSIDE_TRIAL_PERIOD);
        }
        if (!collectionWeekdays.contains(collectionDate.getDayOfWeek())) {
            return Optional.of(Rejection.NOT_COLLECTION_DAY);
        }
        if (!withinHorizon(today, collectionDate)) {
            return Optional.of(Rejection.BEYOND_HORIZON);
        }
        if (!deadlines.canApply(now, collectionDate)) {
            return Optional.of(Rejection.PAST_DEADLINE);
        }
        return Optional.empty();
    }

    /** 今日から 60 日目までを含み、61 日目と過去の日は含まない。 */
    public static boolean withinHorizon(LocalDate today, LocalDate date) {
        return !date.isBefore(today) && !date.isAfter(today.plusDays(HORIZON_DAYS));
    }
}
