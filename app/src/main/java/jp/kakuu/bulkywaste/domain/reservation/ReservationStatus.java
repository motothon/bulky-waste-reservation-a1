package jp.kakuu.bulkywaste.domain.reservation;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * 申込の状態と、移ってよい先（Q-1・Q-3・Q-4）。状態の移り変わりはこの表 1 か所だけで決める。
 *
 * <pre>
 * PENDING_PAYMENT --支払済み--> CONFIRMED
 * PENDING_PAYMENT --仮押さえ切れ・申込の締め切り--> EXPIRED
 * PENDING_PAYMENT / CONFIRMED --取消--> CANCELLED
 * EXPIRED --締め切り前に支払済みが届き、枠が残っている--> CONFIRMED
 * </pre>
 */
public enum ReservationStatus {
    PENDING_PAYMENT,
    CONFIRMED,
    CANCELLED,
    EXPIRED;

    private static final Map<ReservationStatus, Set<ReservationStatus>> NEXT = Map.of(
            PENDING_PAYMENT, EnumSet.of(CONFIRMED, EXPIRED, CANCELLED),
            CONFIRMED, EnumSet.of(CANCELLED),
            EXPIRED, EnumSet.of(CONFIRMED),
            CANCELLED, EnumSet.noneOf(ReservationStatus.class));

    public boolean canMoveTo(ReservationStatus next) {
        return NEXT.get(this).contains(next);
    }

    /** 住民・職員が品目を減らす・収集日を変える・取り消すことができる状態。 */
    public boolean isChangeable() {
        return this == PENDING_PAYMENT || this == CONFIRMED;
    }

    /** 枠を使っている状態（DB のトリガが数える状態と同じ）。 */
    public boolean holdsSlot() {
        return this == PENDING_PAYMENT || this == CONFIRMED;
    }
}
