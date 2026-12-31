package jp.kakuu.bulkywaste.application.reservation;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import jp.kakuu.bulkywaste.domain.calendar.BookingWindow;
import jp.kakuu.bulkywaste.domain.calendar.BusinessCalendar;
import jp.kakuu.bulkywaste.domain.calendar.CollectionDeadlines;
import jp.kakuu.bulkywaste.domain.reservation.ItemCatalog;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.util.function.SingletonSupplier;

/** 別紙1・別紙2 の初期データ（画面から直さない、7 章）。最初に使うときに DB から 1 回だけ読む。 */
@Component
public class ReferenceData {

    public record District(int id, String name, Set<DayOfWeek> collectionDays) {
    }

    public record Town(int id, String name, int districtId) {
    }

    private record Loaded(ItemCatalog catalog, List<Town> towns, Map<Integer, District> districts, CollectionDeadlines deadlines,
            BookingWindow window) {
    }

    private final Supplier<Loaded> loaded;

    public ReferenceData(JdbcClient jdbc) {
        this.loaded = SingletonSupplier.of(() -> load(jdbc));
    }

    private static Loaded load(JdbcClient jdbc) {
        ItemCatalog catalog = new ItemCatalog(jdbc.sql("SELECT id, name, fee_yen FROM item ORDER BY accepted DESC, fee_yen, id")
                .query((rs, n) -> new ItemCatalog.Item(rs.getInt("id"), rs.getString("name"), (Integer) rs.getObject("fee_yen")))
                .list());
        List<Town> towns = jdbc.sql("SELECT id, name, district_id FROM town ORDER BY id")
                .query((rs, n) -> new Town(rs.getInt("id"), rs.getString("name"), rs.getInt("district_id"))).list();
        Map<Integer, Set<DayOfWeek>> days = jdbc.sql("SELECT district_id, iso_weekday FROM district_collection_weekday")
                .query((rs, n) -> Map.entry(rs.getInt(1), DayOfWeek.of(rs.getInt(2)))).list().stream()
                .collect(Collectors.groupingBy(Map.Entry::getKey, Collectors.mapping(Map.Entry::getValue, Collectors.toSet())));
        Map<Integer, District> districts = jdbc.sql("SELECT id, name FROM district ORDER BY id")
                .query((rs, n) -> new District(rs.getInt("id"), rs.getString("name"), Set.copyOf(days.get(rs.getInt("id")))))
                .list().stream().collect(Collectors.toUnmodifiableMap(District::id, d -> d));
        Set<LocalDate> holidays = new HashSet<>(jdbc.sql("SELECT holiday_date FROM holiday").query(LocalDate.class).list());
        CollectionDeadlines deadlines = new CollectionDeadlines(new BusinessCalendar(holidays));
        return new Loaded(catalog, towns, districts, deadlines, new BookingWindow(deadlines));
    }

    public ItemCatalog catalog() {
        return loaded.get().catalog();
    }

    public List<Town> towns() {
        return loaded.get().towns();
    }

    public Optional<Town> town(int id) {
        return towns().stream().filter(t -> t.id() == id).findFirst();
    }

    public District district(int id) {
        return loaded.get().districts().get(id);
    }

    public List<District> districts() {
        return loaded.get().districts().values().stream().sorted(java.util.Comparator.comparingInt(District::id)).toList();
    }

    public CollectionDeadlines deadlines() {
        return loaded.get().deadlines();
    }

    public BookingWindow bookingWindow() {
        return loaded.get().window();
    }
}
