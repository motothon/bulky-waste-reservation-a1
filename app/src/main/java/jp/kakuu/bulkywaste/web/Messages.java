package jp.kakuu.bulkywaste.web;

import java.util.EnumMap;
import java.util.Map;
import jp.kakuu.bulkywaste.domain.reservation.ReservationStatus;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation.Reason;
import org.springframework.http.HttpStatus;

/** 受け付けない理由を、画面の文言と HTTP の状態に変える（入力の誤りは 400、今の状態では受けられないものは 409）。 */
public final class Messages {

    private static final Map<Reason, String> TEXT = new EnumMap<>(Map.ofEntries(
            Map.entry(Reason.NO_ITEMS, "品目を 1 個以上選んでください。全部をやめるときは「取り消す」を使ってください。"),
            Map.entry(Reason.TOO_MANY_ITEMS, "1 回の申し込みは合わせて 10 個までです。"),
            Map.entry(Reason.UNKNOWN_ITEM, "選べない品目が含まれています。"),
            Map.entry(Reason.QUANTITY_INVALID, "個数は 0 以上で入れてください。"),
            Map.entry(Reason.ITEM_NOT_ACCEPTED, "テレビ・エアコン・冷蔵庫・洗濯機は、法律で別の出し方が決まっているため受け付けません。"),
            Map.entry(Reason.UNKNOWN_TOWN, "町名を選び直してください。"),
            Map.entry(Reason.REDUCTION_NOT_SMALLER, "減らす品目を選んでください。"),
            Map.entry(Reason.REDUCTION_INCREASES, "品目は減らすことだけができます。増やすときは、別に申し込んでください。"),
            Map.entry(Reason.SAME_DATE, "今と違う収集日を選んでください。"),
            Map.entry(Reason.REFUND_AMOUNT_INVALID, "返す金額（1 円以上）と理由を入れてください。"),
            Map.entry(Reason.BEFORE_RECEPTION_START, "受け付けは 2027 年 4 月 1 日（木）9 時に始まります。"),
            Map.entry(Reason.OUTSIDE_TRIAL_PERIOD, "試行の期間（収集日 9 月 30 日まで）の外のため受け付けられません。"),
            Map.entry(Reason.NOT_COLLECTION_DAY, "その日はこの地区の収集日ではありません。"),
            Map.entry(Reason.BEYOND_HORIZON, "申し込めるのは今日から 60 日先までの収集日です。"),
            Map.entry(Reason.PAST_APPLICATION_DEADLINE, "その収集日の申し込みは締め切りました（収集日の 3 開庁日前の 17 時まで）。"),
            Map.entry(Reason.PAST_CHANGE_DEADLINE, "変更と取り消しは締め切りました（収集日の 2 開庁日前の 17 時まで）。"),
            Map.entry(Reason.SLOT_FULL, "その収集日は枠がいっぱいです。ほかの日を選んでください。"),
            Map.entry(Reason.NOT_CHANGEABLE, "この申し込みは、もう変更や取り消しができません。"),
            Map.entry(Reason.NOT_PAYABLE, "支払いの期限を過ぎたか、支払いが要らない状態です。"),
            Map.entry(Reason.NOTHING_TO_REFUND, "返せる支払いがありません。"),
            Map.entry(Reason.REFUND_EXCEEDS_PAID, "返す金額の合計が、支払われた金額を超えます。"),
            Map.entry(Reason.NOT_COLLECTION_TODAY, "収集の結果は、収集日の当日だけ登録・訂正できます。"),
            Map.entry(Reason.NOT_COLLECTABLE, "確定していない申し込みには、収集の結果を登録できません。")));

    private static final Map<ReservationStatus, String> STATUS = new EnumMap<>(Map.of(
            ReservationStatus.PENDING_PAYMENT, "支払待ち",
            ReservationStatus.CONFIRMED, "確定",
            ReservationStatus.CANCELLED, "取消",
            ReservationStatus.EXPIRED, "期限切れ（未払い）"));

    private Messages() {
    }

    public static String text(Reason reason) {
        return TEXT.get(reason);
    }

    public static HttpStatus status(RuleViolation e) {
        return e.reason().isInputError() ? HttpStatus.BAD_REQUEST : HttpStatus.CONFLICT;
    }

    public static String status(ReservationStatus s) {
        return STATUS.get(s);
    }

    public static String result(String collectionResult) {
        if (collectionResult == null) {
            return "未登録";
        }
        return "COLLECTED".equals(collectionResult) ? "収集した" : "出ていなかった";
    }
}
