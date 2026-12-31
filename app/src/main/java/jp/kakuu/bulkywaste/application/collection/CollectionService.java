package jp.kakuu.bulkywaste.application.collection;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jp.kakuu.bulkywaste.application.audit.AuditTrail;
import jp.kakuu.bulkywaste.application.audit.AuditTrail.Target;
import jp.kakuu.bulkywaste.application.reservation.ReferenceData;
import jp.kakuu.bulkywaste.application.reservation.Reservation;
import jp.kakuu.bulkywaste.application.reservation.Reservations;
import jp.kakuu.bulkywaste.application.support.Actor;
import jp.kakuu.bulkywaste.application.support.NotFoundException;
import jp.kakuu.bulkywaste.application.support.Sql;
import jp.kakuu.bulkywaste.domain.calendar.BusinessTime;
import jp.kakuu.bulkywaste.domain.reservation.ReservationStatus;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation.Reason;
import jp.kakuu.bulkywaste.domain.reservation.TimeRules;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 業者の収集リストと収集の結果（3.5）。自社の地区の、今日から 7 日先までの確定した申込だけを見せる。
 * 行の型にメールアドレスと金額を持たせないので、画面に出しようがない（K-4）。
 */
@Service
public class CollectionService {

    public enum Result { COLLECTED, NOT_PUT_OUT }

    /** 業者に見せる 1 件。メールアドレスと金額は持たない。 */
    public record Entry(long reservationId, String receptionNo, LocalDate collectionDate, String applicantName, String address,
            String phone, String putOutPlace, Map<String, Integer> items, String result, boolean canRecord) {
    }

    private record Row(long id, String receptionNo, LocalDate date, String name, String town, String address, String phone,
            String place, String result) {
    }

    private final JdbcClient jdbc;
    private final ReferenceData ref;
    private final Reservations reservations;
    private final AuditTrail audit;
    private final Clock clock;

    public CollectionService(JdbcClient jdbc, ReferenceData ref, Reservations reservations, AuditTrail audit, Clock clock) {
        this.jdbc = jdbc;
        this.ref = ref;
        this.reservations = reservations;
        this.audit = audit;
        this.clock = clock;
    }

    public int districtOf(long vendorUserId) {
        return jdbc.sql("SELECT d.id FROM user_account u JOIN district d ON d.vendor_id = u.vendor_id WHERE u.id = ?")
                .param(vendorUserId).query(Integer.class).single();
    }

    public List<Entry> list(long vendorUserId) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, BusinessTime.ZONE);
        return jdbc.sql("""
                SELECT r.id, r.reception_no, r.collection_date, r.applicant_name, t.name AS town, r.address, r.phone,
                       r.put_out_place, r.collection_result
                  FROM reservation r JOIN town t ON t.id = r.town_id
                 WHERE r.district_id = ? AND r.status = 'CONFIRMED' AND r.collection_date BETWEEN ? AND ?
                 ORDER BY r.collection_date, r.reception_no
                """).params(districtOf(vendorUserId), today, TimeRules.vendorListLastDate(today))
                .query((rs, n) -> new Row(rs.getLong(1), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9)))
                .list().stream()
                .map(r -> new Entry(r.id(), r.receptionNo(), r.date(), r.name(), r.town() + r.address(), r.phone(), r.place(),
                        itemNames(r.id()), r.result(), TimeRules.canRecordResult(now, r.date())))
                .toList();
    }

    /** 収集日の当日だけ登録でき、当日のうちなら直せる（U-13: 24 時まで）。ほかの地区の申込は無いものとして扱う。 */
    @Transactional
    public void record(long vendorUserId, long reservationId, Result result) {
        Instant now = clock.instant();
        Reservation r = reservations.lock(reservationId);
        if (r.districtId() != districtOf(vendorUserId)) {
            throw new NotFoundException("reservation");
        }
        if (r.status() != ReservationStatus.CONFIRMED) {
            throw new RuleViolation(Reason.NOT_COLLECTABLE);
        }
        if (!TimeRules.canRecordResult(now, r.collectionDate())) {
            throw new RuleViolation(Reason.NOT_COLLECTION_TODAY);
        }
        jdbc.sql("UPDATE reservation SET collection_result = ?, collection_result_at = ?, updated_at = ? WHERE id = ?")
                .params(result.name(), Sql.ts(now), Sql.ts(now), reservationId).update();
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("before", r.collectionResult());
        detail.put("after", result.name());
        audit.record(Actor.vendor(vendorUserId), "COLLECTION_RESULT_RECORDED", Target.COLLECTION_RESULT, reservationId, now, detail);
    }

    private Map<String, Integer> itemNames(long reservationId) {
        Map<String, Integer> named = new LinkedHashMap<>();
        reservations.items(reservationId).forEach((id, qty) -> named.put(ref.catalog().find(id).orElseThrow().name(), qty));
        return named;
    }
}
