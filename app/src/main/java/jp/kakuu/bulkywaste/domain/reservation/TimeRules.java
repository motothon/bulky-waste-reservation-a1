package jp.kakuu.bulkywaste.domain.reservation;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import jp.kakuu.bulkywaste.domain.calendar.BusinessTime;

/** 申込まわりの時刻と金額の小さな決まり。 */
public final class TimeRules {

    /** 支払の途中の枠を取っておく長さ（Q-1）。 */
    public static final Duration HOLD = Duration.ofMinutes(30);

    /** 業者の収集リストに出す範囲（今日から何日先まで、3.5）。 */
    public static final int VENDOR_LIST_DAYS = 7;

    private TimeRules() {
    }

    /** 仮押さえの期限。30 分後か申込の締め切りの早い方（締め切りで未払いなら取り消す、Q-3）。 */
    public static Instant holdExpiresAt(Instant createdAt, Instant applicationDeadline) {
        Instant byHold = createdAt.plus(HOLD);
        return byHold.isBefore(applicationDeadline) ? byHold : applicationDeadline;
    }

    public static LocalDate vendorListLastDate(LocalDate today) {
        return today.plusDays(VENDOR_LIST_DAYS);
    }

    /** 収集の結果は収集日の当日（日本時間の 0:00〜24:00）だけ登録・訂正できる（3.5・U-13）。 */
    public static boolean canRecordResult(Instant now, LocalDate collectionDate) {
        return LocalDate.ofInstant(now, BusinessTime.ZONE).equals(collectionDate);
    }

    /** 品目を減らしたときに返す額。差額を、まだ返せる残りの範囲で返す（4.2）。 */
    public static int reductionRefund(int oldFeeYen, int newFeeYen, int refundableYen) {
        return Math.min(oldFeeYen - newFeeYen, refundableYen);
    }
}
