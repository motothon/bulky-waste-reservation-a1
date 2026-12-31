package jp.kakuu.bulkywaste.application.query;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import jp.kakuu.bulkywaste.application.reservation.ReferenceData;
import jp.kakuu.bulkywaste.application.reservation.Reservation;
import jp.kakuu.bulkywaste.application.reservation.Reservations;
import jp.kakuu.bulkywaste.application.support.Sql;
import jp.kakuu.bulkywaste.domain.calendar.BookingWindow;
import jp.kakuu.bulkywaste.domain.calendar.BusinessTime;
import jp.kakuu.bulkywaste.domain.reservation.ReservationStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** 一覧（3.3）・詳細（3.4）・住民の確認画面（3.2）で読むもの。 */
@Service
public class ReservationQueries {

    /** 一覧の検索条件。空の項目は条件にしない。 */
    public record Criteria(String receptionNo, String name, String phone, LocalDate collectionDate, ReservationStatus status) {
    }

    /**
     * 一覧の 1 行と、職員が気付くべき印（U-12・Q-1・Q-6）。
     *
     * @param mailFailed 送れなかったメールがある
     * @param refundAttention 返金が決済会社に断られた・何度送っても確かめられない
     * @param autoRefunded 受けられない入金を自動で全額返した（枠切れ・締め切り後・古い支払）
     */
    public record Row(long id, String receptionNo, String applicantName, String phone, LocalDate collectionDate, String district,
            ReservationStatus status, String channel, boolean mailFailed, boolean refundAttention, boolean autoRefunded) {
    }

    public record Slot(String district, LocalDate date, int remainingReservations, int remainingItems) {
    }

    public record PaymentLine(String providerPaymentId, int amountYen, String status, boolean current, int refundCommittedYen,
            Instant verifiedAt) {
    }

    public record RefundLine(int amountYen, String status, String reason, String note, Instant requestedAt, Instant verifiedAt,
            int attempts, String lastError, boolean needsAttention) {
    }

    public record MailLine(String kind, String toAddress, String status, String error, Instant createdAt) {
    }

    public record Detail(Reservation reservation, String town, String district, Map<String, Integer> itemNames,
            List<PaymentLine> payments, List<RefundLine> refunds, List<MailLine> mails, int refundableYen) {
    }

    private final JdbcClient jdbc;
    private final Reservations reservations;
    private final ReferenceData ref;
    private final Clock clock;

    public ReservationQueries(JdbcClient jdbc, Reservations reservations, ReferenceData ref, Clock clock) {
        this.jdbc = jdbc;
        this.reservations = reservations;
        this.ref = ref;
        this.clock = clock;
    }

    public List<Row> search(Criteria c) {
        StringBuilder sql = new StringBuilder("""
                SELECT r.id, r.reception_no, r.applicant_name, r.phone, r.collection_date, d.name AS district, r.status, r.channel,
                       EXISTS (SELECT 1 FROM mail_log m WHERE m.reservation_id = r.id AND m.status = 'FAILED') AS mail_failed,
                       EXISTS (SELECT 1 FROM refund f JOIN payment p ON p.id = f.payment_id
                                WHERE p.reservation_id = r.id AND f.needs_attention) AS refund_attention,
                       EXISTS (SELECT 1 FROM refund f JOIN payment p ON p.id = f.payment_id
                                WHERE p.reservation_id = r.id
                                  AND f.reason IN ('SLOT_UNAVAILABLE', 'AFTER_DEADLINE', 'SUPERSEDED_PAYMENT')) AS auto_refunded
                  FROM reservation r JOIN district d ON d.id = r.district_id
                 WHERE true
                """);
        List<Object> params = new ArrayList<>();
        if (c.receptionNo() != null) {
            sql.append(" AND r.reception_no = ?");
            params.add(c.receptionNo());
        }
        if (c.name() != null) {
            sql.append(" AND r.applicant_name LIKE ? ESCAPE '\\'");
            params.add("%" + c.name().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        if (c.phone() != null) {
            sql.append(" AND replace(r.phone, '-', '') = ?");
            params.add(c.phone().replace("-", ""));
        }
        if (c.collectionDate() != null) {
            sql.append(" AND r.collection_date = ?");
            params.add(c.collectionDate());
        }
        if (c.status() != null) {
            sql.append(" AND r.status = ?");
            params.add(c.status().name());
        }
        sql.append(" ORDER BY r.collection_date, r.reception_no LIMIT 200");
        return jdbc.sql(sql.toString()).params(params)
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getString("reception_no"), rs.getString("applicant_name"),
                        rs.getString("phone"), rs.getObject("collection_date", LocalDate.class), rs.getString("district"),
                        ReservationStatus.valueOf(rs.getString("status")), rs.getString("channel"), rs.getBoolean("mail_failed"),
                        rs.getBoolean("refund_attention"), rs.getBoolean("auto_refunded")))
                .list();
    }

    /** 今日から 60 日先までの、地区と収集日ごとの枠の残り（3.3）。 */
    public List<Slot> slots() {
        LocalDate today = LocalDate.ofInstant(clock.instant(), BusinessTime.ZONE);
        return jdbc.sql("""
                SELECT d.name, s.collection_date, s.max_reservations - s.reserved_count, s.max_items - s.reserved_items
                  FROM collection_slot s JOIN district d ON d.id = s.district_id
                 WHERE s.collection_date BETWEEN ? AND ? ORDER BY s.collection_date, d.id
                """).params(today, today.plusDays(BookingWindow.HORIZON_DAYS))
                .query((rs, n) -> new Slot(rs.getString(1), rs.getObject(2, LocalDate.class), rs.getInt(3), rs.getInt(4))).list();
    }

    public Detail detail(long id) {
        Reservation r = reservations.get(id);
        List<PaymentLine> payments = jdbc.sql("""
                SELECT provider_payment_id, amount_yen, status, is_current, refund_committed_yen, verified_at
                  FROM payment WHERE reservation_id = ? ORDER BY id
                """).param(id).query((rs, n) -> new PaymentLine(rs.getString(1), rs.getInt(2), rs.getString(3), rs.getBoolean(4),
                        rs.getInt(5), Sql.instant(rs, "verified_at"))).list();
        List<RefundLine> refunds = jdbc.sql("""
                SELECT f.amount_yen, f.status, f.reason, f.reason_note, f.requested_at, f.verified_at, f.attempt_count, f.last_error,
                       f.needs_attention
                  FROM refund f JOIN payment p ON p.id = f.payment_id WHERE p.reservation_id = ? ORDER BY f.id
                """).param(id).query((rs, n) -> new RefundLine(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        Sql.instant(rs, "requested_at"), Sql.instant(rs, "verified_at"), rs.getInt(7), rs.getString(8),
                        rs.getBoolean(9))).list();
        List<MailLine> mails = jdbc.sql("""
                SELECT kind, to_address, status, error_message, created_at FROM mail_log WHERE reservation_id = ? ORDER BY id
                """).param(id).query((rs, n) -> new MailLine(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        Sql.instant(rs, "created_at"))).list();
        Map<String, Integer> names = new java.util.LinkedHashMap<>();
        r.items().forEach((item, qty) -> names.put(ref.catalog().find(item).orElseThrow().name(), qty));
        int refundable = payments.stream().filter(p -> p.current() && "SUCCEEDED".equals(p.status()))
                .mapToInt(p -> p.amountYen() - p.refundCommittedYen()).sum();
        return new Detail(r, ref.town(r.townId()).orElseThrow().name(), ref.district(r.districtId()).name(), names, payments, refunds,
                mails, refundable);
    }
}
