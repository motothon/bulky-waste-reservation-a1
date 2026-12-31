package jp.kakuu.bulkywaste.domain.reservation;

/** 返金の理由。DB の refund.reason と同じ値。 */
public enum RefundReason {
    /** 締め切り前の取消（全額）、または取り消した申込に後から届いた入金（全額）。 */
    CANCELLED,
    /** 締め切り前に品目を減らした分。 */
    ITEMS_REDUCED,
    /** 職員が金額と理由を入れて返す（3.4、締め切り後も可）。 */
    STAFF_DECISION,
    /** 有効でなくなった古い支払に届いた入金（Q-4）。 */
    SUPERSEDED_PAYMENT,
    /** 仮押さえを空けた後に入金が届き、枠が残っていなかった（Q-1）。 */
    SLOT_UNAVAILABLE,
    /** 申込の締め切り後に入金が届いた（Q-3）。 */
    AFTER_DEADLINE
}
