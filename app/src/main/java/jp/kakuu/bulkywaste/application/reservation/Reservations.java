package jp.kakuu.bulkywaste.application.reservation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import jp.kakuu.bulkywaste.application.support.NotFoundException;
import jp.kakuu.bulkywaste.application.support.Sql;
import jp.kakuu.bulkywaste.domain.reservation.ReservationStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** 申込の行の読み出しと行ロック。変更する処理は必ず {@link #lock} で申込の行を先に押さえる（ロックの順: 申込 → 支払 → 枠）。 */
@Component
public class Reservations {

    private static final String COLUMNS = """
            id, reception_no, channel, status, town_id, district_id, collection_date, applicant_name, address, phone, email,
            put_out_place, total_items, total_fee_yen, hold_expires_at, collection_result, collection_result_at, created_at
            """;

    private final JdbcClient jdbc;

    public Reservations(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 確認画面の URL のトークンを、DB に残す SHA-256 にする（平文は DB に残さない）。 */
    public static byte[] tokenHash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public Optional<Long> idByToken(String token) {
        return jdbc.sql("SELECT id FROM reservation WHERE access_token_hash = ?").param(tokenHash(token)).query(Long.class).optional();
    }

    public Reservation get(long id) {
        return find("SELECT " + COLUMNS + " FROM reservation WHERE id = ?", id);
    }

    public Reservation lock(long id) {
        return find("SELECT " + COLUMNS + " FROM reservation WHERE id = ? FOR UPDATE", id);
    }

    private Reservation find(String sql, long id) {
        return jdbc.sql(sql).param(id).query((rs, n) -> map(rs, items(id))).optional()
                .orElseThrow(() -> new NotFoundException("reservation"));
    }

    public Map<Integer, Integer> items(long id) {
        Map<Integer, Integer> items = new LinkedHashMap<>();
        jdbc.sql("SELECT item_id, quantity FROM reservation_item WHERE reservation_id = ? ORDER BY item_id").param(id)
                .query((ResultSet rs) -> {
                    items.put(rs.getInt(1), rs.getInt(2));
                });
        return items;
    }

    private static Reservation map(ResultSet rs, Map<Integer, Integer> items) throws SQLException {
        return new Reservation(
                rs.getLong("id"),
                rs.getString("reception_no"),
                rs.getString("channel"),
                ReservationStatus.valueOf(rs.getString("status")),
                rs.getInt("town_id"),
                rs.getInt("district_id"),
                rs.getObject("collection_date", LocalDate.class),
                rs.getString("applicant_name"),
                rs.getString("address"),
                rs.getString("phone"),
                rs.getString("email"),
                rs.getString("put_out_place"),
                rs.getInt("total_items"),
                rs.getInt("total_fee_yen"),
                Sql.instant(rs, "hold_expires_at"),
                rs.getString("collection_result"),
                Sql.instant(rs, "collection_result_at"),
                Sql.instant(rs, "created_at"),
                items);
    }

    /** 明細を入れ替える（品目を減らす）。合計と明細の一致は COMMIT 時に DB が確かめる。 */
    public void replaceItems(long id, Map<Integer, Integer> quantities, Map<Integer, Integer> unitFees) {
        jdbc.sql("DELETE FROM reservation_item WHERE reservation_id = ?").param(id).update();
        quantities.forEach((item, qty) -> jdbc.sql(
                "INSERT INTO reservation_item (reservation_id, item_id, quantity, unit_fee_yen) VALUES (?, ?, ?, ?)")
                .params(id, item, qty, unitFees.get(item)).update());
    }
}
