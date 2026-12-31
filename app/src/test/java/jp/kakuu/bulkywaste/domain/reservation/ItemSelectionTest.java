package jp.kakuu.bulkywaste.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation.Reason;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** 品目と手数料（別紙2）、1 回 10 個まで（3.1）、受け付けない 4 品目（K-6）、品目を減らす（3.2）。 */
class ItemSelectionTest {

    static final int CHAIR = 1;
    static final int BICYCLE = 10;
    static final int CHEST = 16;
    static final int CUPBOARD = 19;
    static final int TV = 91;

    /** 別紙2 から書き起こした一部（いす 400、自転車 800、たんす 1200、食器棚 2000、テレビは受け付けない）。 */
    static final ItemCatalog CATALOG = new ItemCatalog(List.of(
            new ItemCatalog.Item(CHAIR, "いす", 400),
            new ItemCatalog.Item(BICYCLE, "自転車", 800),
            new ItemCatalog.Item(CHEST, "たんす", 1200),
            new ItemCatalog.Item(CUPBOARD, "食器棚", 2000),
            new ItemCatalog.Item(TV, "テレビ", null)));

    static Reason rejection(Runnable action) {
        try {
            action.run();
        } catch (RuleViolation e) {
            return e.reason();
        }
        throw new AssertionError("受け付けてしまった");
    }

    @Nested
    class 申し込む {

        @Test
        void 手数料は品目ごとの金額に個数をかけた合計で消費税は足さない() {
            ItemSelection s = ItemSelection.of(Map.of(CHAIR, 2, BICYCLE, 1, CUPBOARD, 1), CATALOG);
            assertThat(s.totalFeeYen()).isEqualTo(2 * 400 + 800 + 2000);
            assertThat(s.totalItems()).isEqualTo(4);
        }

        @Test
        void 合わせて10個ちょうどは受け付け_11個は受け付けない() {
            assertThat(ItemSelection.of(Map.of(CHAIR, 6, CHEST, 4), CATALOG).totalItems()).isEqualTo(10);
            assertThat(rejection(() -> ItemSelection.of(Map.of(CHAIR, 6, CHEST, 5), CATALOG))).isEqualTo(Reason.TOO_MANY_ITEMS);
        }

        @Test
        void 個数0の品目は無視し_全部0なら受け付けない() {
            assertThat(ItemSelection.of(Map.of(CHAIR, 1, CHEST, 0), CATALOG).quantities()).containsOnlyKeys(CHAIR);
            assertThat(rejection(() -> ItemSelection.of(Map.of(CHAIR, 0), CATALOG))).isEqualTo(Reason.NO_ITEMS);
        }

        @Test
        void テレビは受け付けない() {
            assertThat(rejection(() -> ItemSelection.of(Map.of(CHAIR, 1, TV, 1), CATALOG))).isEqualTo(Reason.ITEM_NOT_ACCEPTED);
        }

        @Test
        void 表に無い品目と負の個数は入力の誤り() {
            assertThat(rejection(() -> ItemSelection.of(Map.of(999, 1), CATALOG))).isEqualTo(Reason.UNKNOWN_ITEM);
            assertThat(rejection(() -> ItemSelection.of(Map.of(CHAIR, -1, CHEST, 2), CATALOG))).isEqualTo(Reason.QUANTITY_INVALID);
            assertThat(Reason.UNKNOWN_ITEM.isInputError()).isTrue();
        }
    }

    @Nested
    class 品目を減らす {

        final ItemSelection current = ItemSelection.of(Map.of(CHAIR, 3, CHEST, 1), CATALOG);

        @Test
        void 減らした後の手数料が新しい合計になる() {
            ItemSelection reduced = current.reduceTo(Map.of(CHAIR, 1, CHEST, 1), CATALOG);
            assertThat(reduced.totalFeeYen()).isEqualTo(400 + 1200);
            assertThat(reduced.totalItems()).isEqualTo(2);
        }

        @Test
        void 品目を0にすると明細から消える() {
            assertThat(current.reduceTo(Map.of(CHAIR, 3, CHEST, 0), CATALOG).quantities()).containsOnlyKeys(CHAIR);
        }

        @Test
        void 増やすことと新しい品目を足すことはできない() {
            assertThat(rejection(() -> current.reduceTo(Map.of(CHAIR, 4, CHEST, 0), CATALOG))).isEqualTo(Reason.REDUCTION_INCREASES);
            assertThat(rejection(() -> current.reduceTo(Map.of(CHAIR, 1, BICYCLE, 1), CATALOG)))
                    .isEqualTo(Reason.REDUCTION_INCREASES);
        }

        @Test
        void 変わらないときと全部0のときは受け付けない() {
            assertThat(rejection(() -> current.reduceTo(Map.of(CHAIR, 3, CHEST, 1), CATALOG)))
                    .isEqualTo(Reason.REDUCTION_NOT_SMALLER);
            assertThat(rejection(() -> current.reduceTo(Map.of(CHAIR, 0, CHEST, 0), CATALOG))).isEqualTo(Reason.NO_ITEMS);
        }

        @Test
        void 書かなかった品目は0として扱う() {
            assertThat(current.reduceTo(Map.of(CHAIR, 2), CATALOG).quantities()).isEqualTo(Map.of(CHAIR, 2));
        }
    }
}
