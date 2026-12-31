package jp.kakuu.bulkywaste.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import jp.kakuu.bulkywaste.domain.calendar.BusinessCalendar;
import jp.kakuu.bulkywaste.domain.calendar.CollectionDeadlines;
import jp.kakuu.bulkywaste.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 初期データが依頼書 別紙1・別紙2 と一致すること。期待値は別紙の表から書き起こした。 */
@IntegrationTest
class ReferenceDataTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void 別紙1_町名8と地区2の対応() {
        Map<String, String> expected = new TreeMap<>(Map.of(
                "朝日町", "東", "泉町", "東", "梅園町", "東", "大手町", "東",
                "川上町", "西", "桜台", "西", "杉並木町", "西", "高砂町", "西"));
        Map<String, String> actual = new TreeMap<>();
        jdbc.query("SELECT t.name, d.name FROM town t JOIN district d ON d.id = t.district_id",
                rs -> {
                    actual.put(rs.getString(1), rs.getString(2));
                });
        assertThat(actual).isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM town", Integer.class)).isEqualTo(8);
    }

    @Test
    void 別紙1_地区2と業者2と収集曜日() {
        Map<String, String> vendorByDistrict = new TreeMap<>();
        jdbc.query("SELECT d.name, v.name FROM district d JOIN vendor v ON v.id = d.vendor_id",
                rs -> {
                    vendorByDistrict.put(rs.getString(1), rs.getString(2));
                });
        assertThat(vendorByDistrict).isEqualTo(Map.of("東", "架空清掃", "西", "架空環境サービス"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vendor", Integer.class)).isEqualTo(2);

        assertThat(weekdaysOf("東")).isEqualTo(Set.of(DayOfWeek.TUESDAY, DayOfWeek.FRIDAY));
        assertThat(weekdaysOf("西")).isEqualTo(Set.of(DayOfWeek.MONDAY, DayOfWeek.THURSDAY));
    }

    @Test
    void 別紙1_祝日8日() {
        List<LocalDate> holidays = jdbc.queryForList("SELECT holiday_date FROM holiday ORDER BY 1", LocalDate.class);
        assertThat(holidays).containsExactly(
                LocalDate.of(2027, 4, 29), LocalDate.of(2027, 5, 3), LocalDate.of(2027, 5, 4), LocalDate.of(2027, 5, 5),
                LocalDate.of(2027, 7, 19), LocalDate.of(2027, 8, 11), LocalDate.of(2027, 9, 20), LocalDate.of(2027, 9, 23));
    }

    @Test
    void DBの祝日で計算した締切が別紙1の例と一致する() {
        Set<LocalDate> holidays = new HashSet<>(jdbc.queryForList("SELECT holiday_date FROM holiday", LocalDate.class));
        CollectionDeadlines deadlines = new CollectionDeadlines(new BusinessCalendar(holidays));
        LocalDate collection = LocalDate.of(2027, 5, 7);
        assertThat(deadlines.applicationDeadline(collection)).isEqualTo(OffsetDateTime.parse("2027-04-28T17:00:00+09:00").toInstant());
        assertThat(deadlines.changeDeadline(collection)).isEqualTo(OffsetDateTime.parse("2027-04-30T17:00:00+09:00").toInstant());
    }

    @Test
    void 別紙2_品目と手数料の全行と受け付けない4品目() {
        Map<String, Integer> expectedFees = new TreeMap<>();
        for (String n : List.of("いす", "座いす", "ふとん", "毛布", "電気ストーブ", "掃除機", "炊飯器", "ゴルフバッグ")) {
            expectedFees.put(n, 400);
        }
        for (String n : List.of("カーペット", "自転車", "テーブル（一番長い辺が1m未満）", "本棚（高さ1m未満）", "ソファ（1人用）")) {
            expectedFees.put(n, 800);
        }
        for (String n : List.of("テーブル（一番長い辺が1m以上）", "本棚（高さ1m以上）", "たんす", "ベッドの枠", "マットレス")) {
            expectedFees.put(n, 1200);
        }
        for (String n : List.of("食器棚", "ソファ（2人以上）")) {
            expectedFees.put(n, 2000);
        }
        Map<String, Integer> actualFees = new TreeMap<>();
        jdbc.query("SELECT name, fee_yen FROM item WHERE accepted", rs -> {
            actualFees.put(rs.getString(1), rs.getInt(2));
        });
        assertThat(actualFees).isEqualTo(expectedFees);

        List<String> rejected = jdbc.queryForList(
                "SELECT name FROM item WHERE NOT accepted AND fee_yen IS NULL ORDER BY name", String.class);
        assertThat(rejected).containsExactlyInAnyOrder("テレビ", "エアコン", "冷蔵庫", "洗濯機");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM item", Integer.class)).isEqualTo(20 + 4);
    }

    @Test
    void 職員3人と業者2社の初期アカウント() {
        List<String> staff = jdbc.queryForList("SELECT login_id FROM user_account WHERE role = 'STAFF' ORDER BY 1", String.class);
        assertThat(staff).containsExactly("staff01", "staff02", "staff03");
        Map<String, String> vendors = new TreeMap<>();
        jdbc.query("SELECT u.login_id, v.name FROM user_account u JOIN vendor v ON v.id = u.vendor_id WHERE u.role = 'VENDOR'",
                rs -> {
                    vendors.put(rs.getString(1), rs.getString(2));
                });
        assertThat(vendors).isEqualTo(Map.of("vendor-east", "架空清掃", "vendor-west", "架空環境サービス"));
    }

    @Test
    void 収集枠は試行期間の各地区の収集曜日すべてにあり祝日も含む() {
        List<String> expected = new ArrayList<>();
        for (LocalDate d = LocalDate.of(2027, 4, 6); !d.isAfter(LocalDate.of(2027, 9, 30)); d = d.plusDays(1)) {
            DayOfWeek w = d.getDayOfWeek();
            if (w == DayOfWeek.TUESDAY || w == DayOfWeek.FRIDAY) {
                expected.add("東 " + d);
            }
            if (w == DayOfWeek.MONDAY || w == DayOfWeek.THURSDAY) {
                expected.add("西 " + d);
            }
        }
        List<String> actual = jdbc.queryForList("""
                SELECT d.name || ' ' || s.collection_date FROM collection_slot s JOIN district d ON d.id = s.district_id
                 WHERE s.max_reservations = 30 AND s.max_items = 60 AND s.reserved_count = 0 AND s.reserved_items = 0
                """, String.class);
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(actual).contains("西 2027-05-03", "東 2027-05-04", "西 2027-09-23");
    }

    private Set<DayOfWeek> weekdaysOf(String districtName) {
        return new HashSet<>(jdbc.query("""
                SELECT w.iso_weekday FROM district_collection_weekday w JOIN district d ON d.id = w.district_id WHERE d.name = ?
                """, (rs, i) -> DayOfWeek.of(rs.getInt(1)), districtName));
    }
}
