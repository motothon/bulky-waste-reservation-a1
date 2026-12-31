package jp.kakuu.bulkywaste.domain.reservation;

import java.util.Map;
import java.util.TreeMap;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation.Reason;

/** 1 件の申込の品目と個数。作れた時点で「受け付ける品目だけ・合わせて 1〜10 個」が成り立つ（3.1・K-6）。 */
public final class ItemSelection {

    public static final int MAX_ITEMS = 10;

    private final Map<Integer, Integer> quantities;
    private final int totalItems;
    private final int totalFeeYen;

    private ItemSelection(Map<Integer, Integer> quantities, int totalItems, int totalFeeYen) {
        this.quantities = Map.copyOf(quantities);
        this.totalItems = totalItems;
        this.totalFeeYen = totalFeeYen;
    }

    /** 品目 id → 個数。個数 0 の品目は無いものとして扱う。 */
    public static ItemSelection of(Map<Integer, Integer> requested, ItemCatalog catalog) {
        Map<Integer, Integer> kept = new TreeMap<>();
        int items = 0;
        int fee = 0;
        for (Map.Entry<Integer, Integer> e : requested.entrySet()) {
            int qty = e.getValue();
            if (qty < 0) {
                throw new RuleViolation(Reason.QUANTITY_INVALID);
            }
            ItemCatalog.Item item = catalog.find(e.getKey()).orElseThrow(() -> new RuleViolation(Reason.UNKNOWN_ITEM));
            if (qty == 0) {
                continue;
            }
            if (!item.accepted()) {
                throw new RuleViolation(Reason.ITEM_NOT_ACCEPTED);
            }
            kept.put(item.id(), qty);
            items += qty;
            fee += qty * item.feeYen();
        }
        if (items == 0) {
            throw new RuleViolation(Reason.NO_ITEMS);
        }
        if (items > MAX_ITEMS) {
            throw new RuleViolation(Reason.TOO_MANY_ITEMS);
        }
        return new ItemSelection(kept, items, fee);
    }

    /** 品目を減らす（3.2）。書かなかった品目は 0。増やすこと・新しい品目を足すことはできない。 */
    public ItemSelection reduceTo(Map<Integer, Integer> requested, ItemCatalog catalog) {
        for (Map.Entry<Integer, Integer> e : requested.entrySet()) {
            if (e.getValue() > quantities.getOrDefault(e.getKey(), 0)) {
                throw new RuleViolation(Reason.REDUCTION_INCREASES);
            }
        }
        ItemSelection reduced = of(requested, catalog);
        if (reduced.totalItems >= totalItems) {
            throw new RuleViolation(Reason.REDUCTION_NOT_SMALLER);
        }
        return reduced;
    }

    public Map<Integer, Integer> quantities() {
        return quantities;
    }

    public int totalItems() {
        return totalItems;
    }

    public int totalFeeYen() {
        return totalFeeYen;
    }
}
