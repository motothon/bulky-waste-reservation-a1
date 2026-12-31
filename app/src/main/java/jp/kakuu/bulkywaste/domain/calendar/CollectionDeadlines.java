package jp.kakuu.bulkywaste.domain.calendar;

import java.time.Instant;
import java.time.LocalDate;

/** 収集日ごとの締め切り。申込は 3 開庁日前、変更・取消は 2 開庁日前の 17:00（依頼書 3.1・3.2）。 */
public final class CollectionDeadlines {

    static final int APPLICATION_BUSINESS_DAYS = 3;
    static final int CHANGE_BUSINESS_DAYS = 2;

    private final BusinessCalendar calendar;

    public CollectionDeadlines(BusinessCalendar calendar) {
        this.calendar = calendar;
    }

    public Instant applicationDeadline(LocalDate collectionDate) {
        return at17(calendar.businessDaysBefore(collectionDate, APPLICATION_BUSINESS_DAYS));
    }

    public Instant changeDeadline(LocalDate collectionDate) {
        return at17(calendar.businessDaysBefore(collectionDate, CHANGE_BUSINESS_DAYS));
    }

    /** 締め切りの時刻ちょうどは受け付けない。 */
    public boolean canApply(Instant now, LocalDate collectionDate) {
        return now.isBefore(applicationDeadline(collectionDate));
    }

    public boolean canChange(Instant now, LocalDate collectionDate) {
        return now.isBefore(changeDeadline(collectionDate));
    }

    private static Instant at17(LocalDate date) {
        return date.atTime(BusinessTime.DEADLINE_TIME).atZone(BusinessTime.ZONE).toInstant();
    }
}
