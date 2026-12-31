package jp.kakuu.bulkywaste.application.reservation;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jp.kakuu.bulkywaste.application.audit.AuditTrail;
import jp.kakuu.bulkywaste.application.audit.AuditTrail.Target;
import jp.kakuu.bulkywaste.application.mail.MailKind;
import jp.kakuu.bulkywaste.application.mail.Mails;
import jp.kakuu.bulkywaste.application.mail.Notifier;
import jp.kakuu.bulkywaste.application.payment.PaymentGateway;
import jp.kakuu.bulkywaste.application.payment.Payments;
import jp.kakuu.bulkywaste.application.refund.RefundService;
import jp.kakuu.bulkywaste.application.support.Actor;
import jp.kakuu.bulkywaste.application.support.Sql;
import jp.kakuu.bulkywaste.domain.calendar.BookingWindow;
import jp.kakuu.bulkywaste.domain.reservation.ItemCatalog;
import jp.kakuu.bulkywaste.domain.reservation.ItemSelection;
import jp.kakuu.bulkywaste.domain.reservation.RefundReason;
import jp.kakuu.bulkywaste.domain.reservation.ReservationStatus;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation.Reason;
import jp.kakuu.bulkywaste.domain.reservation.TimeRules;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 申込・支払の開始・品目を減らす・収集日を変える・取消・職員の返金（3.1〜3.4）。
 * 住民と職員は同じ処理を通り、締め切りも同じ。違いは操作した人（監査ログ）と電話の代理入力の印だけ。
 * 枠（30 件・60 個）は申込の行を書くと DB のトリガが数え、超えると CHECK で止まる（K-1）。
 */
@Service
public class ReservationService {

    /** 住民・職員が入れる申込の内容（入口で形を確かめ、正規化してから渡す）。 */
    public record Application(int townId, LocalDate collectionDate, Map<Integer, Integer> quantities, String applicantName,
            String address, String phone, String email, String putOutPlace) {
    }

    /** @param token 確認画面の URL に入る乱数。DB には SHA-256 だけを残すので、ここでしか分からない。 */
    public record Created(long id, String receptionNo, String token) {
    }

    /** 申込の画面に出す、選べる収集日と枠の残り。 */
    public record AvailableDate(LocalDate date, int remainingReservations, int remainingItems) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final ReferenceData ref;
    private final Reservations reservations;
    private final Payments payments;
    private final PaymentGateway gateway;
    private final RefundService refunds;
    private final AuditTrail audit;
    private final Notifier notifier;
    private final Clock clock;
    private final String publicBaseUrl;

    public ReservationService(JdbcClient jdbc, ReferenceData ref, Reservations reservations, Payments payments,
            PaymentGateway gateway, RefundService refunds, AuditTrail audit, Notifier notifier, Clock clock,
            @Value("${app.public-base-url}") String publicBaseUrl) {
        this.jdbc = jdbc;
        this.ref = ref;
        this.reservations = reservations;
        this.payments = payments;
        this.gateway = gateway;
        this.refunds = refunds;
        this.audit = audit;
        this.notifier = notifier;
        this.clock = clock;
        this.publicBaseUrl = publicBaseUrl;
    }

    public static String confirmPath(String token) {
        return "/r/" + token;
    }

    /** 町名から地区を決め、今申し込める収集日を枠の残りと一緒に返す（満枠の日も出し、残り 0 と分かるようにする）。 */
    public List<AvailableDate> availableDates(int townId) {
        ReferenceData.Town town = ref.town(townId).orElseThrow(() -> new RuleViolation(Reason.UNKNOWN_TOWN));
        ReferenceData.District district = ref.district(town.districtId());
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, jp.kakuu.bulkywaste.domain.calendar.BusinessTime.ZONE);
        List<AvailableDate> dates = new ArrayList<>();
        jdbc.sql("""
                SELECT collection_date, max_reservations - reserved_count, max_items - reserved_items FROM collection_slot
                 WHERE district_id = ? AND collection_date BETWEEN ? AND ? ORDER BY collection_date
                """).params(district.id(), today, today.plusDays(BookingWindow.HORIZON_DAYS))
                .query((java.sql.ResultSet rs) -> {
                    LocalDate date = rs.getObject(1, LocalDate.class);
                    if (ref.bookingWindow().check(now, date, district.collectionDays()).isEmpty()) {
                        dates.add(new AvailableDate(date, rs.getInt(2), rs.getInt(3)));
                    }
                });
        return dates;
    }

    @Transactional
    public Created apply(Application a, Actor actor) {
        Instant now = clock.instant();
        ReferenceData.Town town = ref.town(a.townId()).orElseThrow(() -> new RuleViolation(Reason.UNKNOWN_TOWN));
        ReferenceData.District district = ref.district(town.districtId());
        checkBookable(now, a.collectionDate(), district);
        ItemSelection items = ItemSelection.of(a.quantities(), ref.catalog());
        Instant hold = TimeRules.holdExpiresAt(now, ref.deadlines().applicationDeadline(a.collectionDate()));
        String token = newToken();
        long id;
        try {
            id = jdbc.sql("""
                    INSERT INTO reservation (reception_no, access_token_hash, channel, status, town_id, district_id, collection_date,
                        applicant_name, address, phone, email, put_out_place, total_items, total_fee_yen, hold_expires_at,
                        created_by_user_id, created_at, updated_at)
                    VALUES ('BW' || lpad(nextval('reception_no_seq')::text, 6, '0'), ?, ?, 'PENDING_PAYMENT', ?, ?, ?, ?, ?, ?, ?,
                        ?, ?, ?, ?, ?, ?, ?)
                    RETURNING id
                    """).params(Reservations.tokenHash(token), actor.isStaff() ? "PHONE" : "ONLINE", town.id(), district.id(),
                            a.collectionDate(), a.applicantName(), a.address(), a.phone(), a.email(), a.putOutPlace(),
                            items.totalItems(), items.totalFeeYen(), Sql.ts(hold), actor.userId(), Sql.ts(now), Sql.ts(now))
                    .query(Long.class).single();
        } catch (DataIntegrityViolationException e) {
            throw slotFullOr(e);
        }
        reservations.replaceItems(id, items.quantities(), unitFees(items));
        Reservation r = reservations.get(id);
        audit.record(actor, "RESERVATION_CREATED", Target.RESERVATION, id, now, Map.of(
                "reception_no", r.receptionNo(), "collection_date", r.collectionDate().toString(), "items", r.items(),
                "total_fee_yen", r.totalFeeYen(), "channel", r.channel()));
        notifier.queue(id, MailKind.APPLICATION_RECEIVED, Mails.applicationReceived(r, publicBaseUrl + confirmPath(token)));
        return new Created(id, r.receptionNo(), token);
    }

    /**
     * 支払を始める（3.2）。有効な支払は 1 つだけで、やり直すたびに新しく作り、古い方は外す（Q-4）。
     *
     * @return 決済会社のカード入力の画面
     */
    @Transactional
    public String startPayment(long id, String returnUrl, Actor actor) {
        Instant now = clock.instant();
        Reservation r = reservations.lock(id);
        if (r.status() != ReservationStatus.PENDING_PAYMENT || !now.isBefore(r.holdExpiresAt())) {
            throw new RuleViolation(Reason.NOT_PAYABLE);
        }
        PaymentGateway.CreatedPayment created = gateway.create(r.receptionNo(), r.totalFeeYen(), returnUrl);
        payments.retireCurrent(id);
        long paymentId = payments.insertCurrent(id, created.paymentId(), r.receptionNo(), r.totalFeeYen(), now);
        audit.record(actor, "PAYMENT_STARTED", Target.PAYMENT, paymentId, now,
                Map.of("reservation_id", id, "amount_yen", r.totalFeeYen(), "provider_payment_id", created.paymentId()));
        return created.payUrl();
    }

    /** 品目を減らす（3.2）。確定済みなら差額を自動で返す。支払待ちなら古い金額の支払を外し、新しい金額で払い直してもらう。 */
    @Transactional
    public void reduceItems(long id, Map<Integer, Integer> quantities, Actor actor) {
        Instant now = clock.instant();
        Reservation r = lockChangeable(id, now);
        ItemCatalog catalog = ref.catalog();
        ItemSelection before = ItemSelection.of(r.items(), catalog);
        ItemSelection after = before.reduceTo(quantities, catalog);
        jdbc.sql("UPDATE reservation SET total_items = ?, total_fee_yen = ?, updated_at = ? WHERE id = ?")
                .params(after.totalItems(), after.totalFeeYen(), Sql.ts(now), id).update();
        reservations.replaceItems(id, after.quantities(), unitFees(after));
        Payments.Payment paid = r.status() == ReservationStatus.CONFIRMED ? payments.currentSucceeded(id).orElseThrow() : null;
        int refund = paid == null ? 0 : TimeRules.reductionRefund(before.totalFeeYen(), after.totalFeeYen(), paid.refundableYen());
        if (paid == null) {
            payments.retireCurrent(id);
        }
        audit.record(actor, "ITEMS_REDUCED", Target.RESERVATION, id, now, Map.of(
                "before", before.quantities(), "after", after.quantities(), "refund_yen", refund));
        notifier.queue(id, MailKind.CHANGED, Mails.changed(reservations.get(id), "品目を減らしました（" + before.totalItems() + "個 → "
                + after.totalItems() + "個）", refund));
        if (refund > 0) {
            refunds.request(paid.id(), refund, RefundReason.ITEMS_REDUCED, null, actor, now);
        }
    }

    /** 収集日を変える（3.2）。新しい日も申込の締め切り前で枠が残っていること。取れなければ元の日のまま（取引ごと戻す）。 */
    @Transactional
    public void changeDate(long id, LocalDate newDate, Actor actor) {
        Instant now = clock.instant();
        Reservation r = lockChangeable(id, now);
        if (newDate.equals(r.collectionDate())) {
            throw new RuleViolation(Reason.SAME_DATE);
        }
        checkBookable(now, newDate, ref.district(r.districtId()));
        Instant hold = r.holdExpiresAt() == null ? null
                : TimeRules.holdExpiresAt(r.createdAt(), ref.deadlines().applicationDeadline(newDate));
        try {
            jdbc.sql("UPDATE reservation SET collection_date = ?, hold_expires_at = ?, updated_at = ? WHERE id = ?")
                    .params(newDate, Sql.ts(hold), Sql.ts(now), id).update();
        } catch (DataIntegrityViolationException e) {
            throw slotFullOr(e);
        }
        audit.record(actor, "COLLECTION_DATE_CHANGED", Target.RESERVATION, id, now,
                Map.of("before", r.collectionDate().toString(), "after", newDate.toString()));
        notifier.queue(id, MailKind.CHANGED, Mails.changed(reservations.get(id), "収集日を変えました（" + r.collectionDate() + " → "
                + newDate + "）", 0));
    }

    /** 全部を取り消す（3.2）。枠はすぐ戻り、確定済みなら返せる残りの全額を自動で返す（4.2）。 */
    @Transactional
    public void cancel(long id, Actor actor) {
        Instant now = clock.instant();
        Reservation r = lockChangeable(id, now);
        jdbc.sql("UPDATE reservation SET status = 'CANCELLED', hold_expires_at = NULL, updated_at = ? WHERE id = ?")
                .params(Sql.ts(now), id).update();
        Payments.Payment paid = r.status() == ReservationStatus.CONFIRMED ? payments.currentSucceeded(id).orElseThrow() : null;
        int refund = paid == null ? 0 : paid.refundableYen();
        audit.record(actor, "RESERVATION_CANCELLED", Target.RESERVATION, id, now,
                Map.of("previous_status", r.status().name(), "refund_yen", refund));
        notifier.queue(id, MailKind.CANCELLED, Mails.cancelled(reservations.get(id), refund));
        if (refund > 0) {
            refunds.request(paid.id(), refund, RefundReason.CANCELLED, null, actor, now);
        }
    }

    /** 市の都合などで、職員が金額と理由を入れて返す（3.4）。締め切りの後でもできる。返せる残りを超えたら受け付けない。 */
    @Transactional
    public void staffRefund(long id, int amountYen, String note, Actor staff) {
        if (!staff.isStaff() || amountYen <= 0 || note == null || note.isBlank()) {
            throw new RuleViolation(Reason.REFUND_AMOUNT_INVALID);
        }
        Instant now = clock.instant();
        reservations.lock(id);
        var paid = payments.currentSucceeded(id).orElseThrow(() -> new RuleViolation(Reason.NOTHING_TO_REFUND));
        if (amountYen > paid.refundableYen()) {
            throw new RuleViolation(Reason.REFUND_EXCEEDS_PAID);
        }
        refunds.request(paid.id(), amountYen, RefundReason.STAFF_DECISION, note.strip(), staff, now);
    }

    /** 仮押さえの期限（30 分か申込の締め切り）を過ぎた支払待ちを取り消して枠を空ける（Q-1・Q-3）。 */
    @Transactional
    public int expireDueHolds() {
        Instant now = clock.instant();
        List<Long> expired = jdbc.sql("""
                UPDATE reservation SET status = 'EXPIRED', hold_expires_at = NULL, updated_at = :now
                 WHERE status = 'PENDING_PAYMENT' AND hold_expires_at <= :now
                RETURNING id
                """).param("now", Sql.ts(now)).query(Long.class).list();
        expired.forEach(id -> audit.record(Actor.system(), "HOLD_EXPIRED", Target.RESERVATION, id, now, Map.of()));
        return expired.size();
    }

    private Reservation lockChangeable(long id, Instant now) {
        Reservation r = reservations.lock(id);
        if (!r.status().isChangeable()) {
            throw new RuleViolation(Reason.NOT_CHANGEABLE);
        }
        if (!ref.deadlines().canChange(now, r.collectionDate())) {
            throw new RuleViolation(Reason.PAST_CHANGE_DEADLINE);
        }
        return r;
    }

    private void checkBookable(Instant now, LocalDate date, ReferenceData.District district) {
        ref.bookingWindow().check(now, date, district.collectionDays()).ifPresent(rejection -> {
            throw new RuleViolation(switch (rejection) {
                case BEFORE_RECEPTION_START -> Reason.BEFORE_RECEPTION_START;
                case OUTSIDE_TRIAL_PERIOD -> Reason.OUTSIDE_TRIAL_PERIOD;
                case NOT_COLLECTION_DAY -> Reason.NOT_COLLECTION_DAY;
                case BEYOND_HORIZON -> Reason.BEYOND_HORIZON;
                case PAST_DEADLINE -> Reason.PAST_APPLICATION_DEADLINE;
            });
        });
    }

    private Map<Integer, Integer> unitFees(ItemSelection items) {
        Map<Integer, Integer> fees = new LinkedHashMap<>();
        items.quantities().keySet().forEach(item -> fees.put(item, ref.catalog().find(item).orElseThrow().feeYen()));
        return fees;
    }

    private static RuntimeException slotFullOr(DataIntegrityViolationException e) {
        if (Sql.violated(e, "slot_count_within_capacity") || Sql.violated(e, "slot_items_within_capacity")) {
            return new RuleViolation(Reason.SLOT_FULL);
        }
        return e;
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
