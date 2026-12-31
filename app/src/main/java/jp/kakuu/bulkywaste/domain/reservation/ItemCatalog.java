package jp.kakuu.bulkywaste.domain.reservation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 品目と 1 個あたりの手数料（別紙2）。手数料の無い品目は受け付けない（テレビ・エアコン・冷蔵庫・洗濯機）。 */
public final class ItemCatalog {

    /** @param feeYen 受け付けない品目は null。 */
    public record Item(int id, String name, Integer feeYen) {

        public boolean accepted() {
            return feeYen != null;
        }
    }

    private final Map<Integer, Item> items = new LinkedHashMap<>();

    public ItemCatalog(List<Item> items) {
        items.forEach(i -> this.items.put(i.id(), i));
    }

    public Optional<Item> find(int id) {
        return Optional.ofNullable(items.get(id));
    }

    /** 申込の画面に出す品目（受け付けるものだけ）。 */
    public List<Item> acceptedItems() {
        return items.values().stream().filter(Item::accepted).toList();
    }
}
