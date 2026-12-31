package jp.kakuu.bulkywaste.domain.reservation;

/** 決まりごとに合わない操作。画面の入口で 4xx と利用者向けの文言に変える。 */
public final class RuleViolation extends RuntimeException {

    /** 受け付けない理由。INPUT は入力の形の誤り（400）、それ以外は今の状態では受け付けない（409）。 */
    public enum Reason {
        NO_ITEMS(true),
        TOO_MANY_ITEMS(true),
        UNKNOWN_ITEM(true),
        QUANTITY_INVALID(true),
        ITEM_NOT_ACCEPTED(true),
        UNKNOWN_TOWN(true),
        REDUCTION_NOT_SMALLER(true),
        REDUCTION_INCREASES(true),
        SAME_DATE(true),
        REFUND_AMOUNT_INVALID(true),
        BEFORE_RECEPTION_START(false),
        OUTSIDE_TRIAL_PERIOD(false),
        NOT_COLLECTION_DAY(false),
        BEYOND_HORIZON(false),
        PAST_APPLICATION_DEADLINE(false),
        PAST_CHANGE_DEADLINE(false),
        SLOT_FULL(false),
        NOT_CHANGEABLE(false),
        NOT_PAYABLE(false),
        NOTHING_TO_REFUND(false),
        REFUND_EXCEEDS_PAID(false),
        NOT_COLLECTION_TODAY(false),
        NOT_COLLECTABLE(false);

        private final boolean input;

        Reason(boolean input) {
            this.input = input;
        }

        public boolean isInputError() {
            return input;
        }
    }

    private final Reason reason;

    public RuleViolation(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
