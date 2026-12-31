package jp.kakuu.bulkywaste.application.payment;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import jp.kakuu.bulkywaste.application.audit.AuditTrail;
import jp.kakuu.bulkywaste.application.audit.AuditTrail.Target;
import jp.kakuu.bulkywaste.application.mail.MailKind;
import jp.kakuu.bulkywaste.application.mail.Mails;
import jp.kakuu.bulkywaste.application.mail.Notifier;
import jp.kakuu.bulkywaste.application.refund.RefundService;
import jp.kakuu.bulkywaste.application.reservation.ReferenceData;
import jp.kakuu.bulkywaste.application.reservation.Reservation;
import jp.kakuu.bulkywaste.application.reservation.Reservations;
import jp.kakuu.bulkywaste.application.support.Actor;
import jp.kakuu.bulkywaste.application.support.NotFoundException;
import jp.kakuu.bulkywaste.application.support.Sql;
import jp.kakuu.bulkywaste.domain.reservation.PaymentOutcome;
import jp.kakuu.bulkywaste.domain.reservation.PaymentOutcome.Decision;
import jp.kakuu.bulkywaste.domain.reservation.RefundReason;
import jp.kakuu.bulkywaste.domain.reservation.ReservationStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 決済会社からの通知（別紙4）。同じ通知が 2 回届く・遅れて届く・順番が入れ替わることがあるため:
 * <ul>
 *   <li>event_id は payment_event の主キーで 1 回だけ処理する（2 回目は何もせず 2xx）。</li>
 *   <li>通知の type をそのまま信じず、決済会社に GET で今の状態を確かめてから記録する（failed の後に succeeded が届いても取りこぼさない）。</li>
 *   <li>確定・全額返金の判断は {@link PaymentOutcome}（Q-1・Q-3・Q-4）。</li>
 * </ul>
 */
@Service
public class PaymentEvents {

    /** 署名を確かめて形を読み取った通知（入口で作る）。 */
    public record Event(String eventId, String type, String providerPaymentId, String orderId, long amount, Instant occurredAt,
            String rawBody) {
    }

    public enum Result { PROCESSED, DUPLICATE }

    private static final Logger LOG = LoggerFactory.getLogger(PaymentEvents.class);

    private final JdbcClient jdbc;
    private final PaymentGateway gateway;
    private final Payments payments;
    private final Reservations reservations;
    private final ReferenceData ref;
    private final RefundService refunds;
    private final AuditTrail audit;
    private final Notifier notifier;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final TransactionTemplate savepoint;

    public PaymentEvents(JdbcClient jdbc, PaymentGateway gateway, Payments payments, Reservations reservations, ReferenceData ref,
            RefundService refunds, AuditTrail audit, Notifier notifier, Clock clock, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.gateway = gateway;
        this.payments = payments;
        this.reservations = reservations;
        this.ref = ref;
        this.refunds = refunds;
        this.audit = audit;
        this.notifier = notifier;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
        this.savepoint = new TransactionTemplate(txManager);
        this.savepoint.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    /** 決済会社に照会できなければ例外（入口で 503 にし、決済会社に送り直してもらう）。 */
    public Result handle(Event event) {
        PaymentGateway.ProviderPayment provider = gateway.get(event.providerPaymentId());
        return tx.execute(s -> {
            Instant now = clock.instant();
            int inserted = jdbc.sql("""
                    INSERT INTO payment_event (event_id, event_type, provider_payment_id, order_id, amount_yen, occurred_at,
                        received_at, raw_body)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (event_id) DO NOTHING
                    """).params(event.eventId(), event.type(), event.providerPaymentId(), event.orderId(), event.amount(),
                            Sql.ts(event.occurredAt()), Sql.ts(now), event.rawBody()).update();
            if (inserted == 0) {
                return Result.DUPLICATE;
            }
            Payments.Payment found = payments.byProviderId(event.providerPaymentId())
                    .orElseThrow(() -> new NotFoundException("payment"));
            Reservation r = reservations.lock(found.reservationId());
            Payments.Payment payment = payments.lock(found.id());
            apply(r, payment, provider, event, now);
            return Result.PROCESSED;
        });
    }

    private void apply(Reservation r, Payments.Payment payment, PaymentGateway.ProviderPayment provider, Event event, Instant now) {
        if (!"PENDING".equals(payment.status())) {
            if ("FAILED".equals(payment.status()) && "succeeded".equals(provider.status())) {
                LOG.error("失敗と記録した支払 {} が決済会社では支払済みになっている", payment.providerPaymentId());
                audit.record(Actor.paymentProvider(), "PAYMENT_STATUS_CONFLICT", Target.PAYMENT, payment.id(), now,
                        Map.of("event_id", event.eventId(), "provider_status", provider.status()));
            }
            return;
        }
        switch (provider.status()) {
            case "succeeded" -> succeeded(r, payment, event, now);
            case "failed" -> {
                settle(payment, "FAILED", event, now);
                audit.record(Actor.paymentProvider(), "PAYMENT_FAILED", Target.PAYMENT, payment.id(), now,
                        Map.of("event_id", event.eventId()));
            }
            default -> LOG.info("通知 {} の支払 {} は決済会社ではまだ {}", event.eventId(), payment.providerPaymentId(), provider.status());
        }
    }

    private void succeeded(Reservation r, Payments.Payment payment, Event event, Instant now) {
        settle(payment, "SUCCEEDED", event, now);
        audit.record(Actor.paymentProvider(), "PAYMENT_SUCCEEDED", Target.PAYMENT, payment.id(), now,
                Map.of("event_id", event.eventId(), "amount_yen", payment.amountYen()));
        Decision decision = PaymentOutcome.decide(r.status(), payment.current(), now,
                ref.deadlines().applicationDeadline(r.collectionDate()));
        switch (decision) {
            case Decision.Confirm c -> confirm(r, now);
            case Decision.ConfirmIfSlotAvailable c -> {
                try {
                    savepoint.executeWithoutResult(sp -> confirm(r, now));
                } catch (DataIntegrityViolationException e) {
                    if (!Sql.violated(e, "slot_count_within_capacity") && !Sql.violated(e, "slot_items_within_capacity")) {
                        throw e;
                    }
                    refundAll(r, payment, RefundReason.SLOT_UNAVAILABLE, now);
                }
            }
            case Decision.RefundAll refund -> {
                if (r.status() == ReservationStatus.PENDING_PAYMENT && refund.reason() == RefundReason.AFTER_DEADLINE) {
                    jdbc.sql("UPDATE reservation SET status = 'EXPIRED', hold_expires_at = NULL, updated_at = ? WHERE id = ?")
                            .params(Sql.ts(now), r.id()).update();
                    audit.record(Actor.system(), "HOLD_EXPIRED", Target.RESERVATION, r.id(), now, Map.of());
                }
                refundAll(r, payment, refund.reason(), now);
            }
        }
    }

    private void settle(Payments.Payment payment, String status, Event event, Instant now) {
        jdbc.sql("UPDATE payment SET status = ?, provider_occurred_at = ?, verified_at = ? WHERE id = ?")
                .params(status, Sql.ts(event.occurredAt()), Sql.ts(now), payment.id()).update();
    }

    private void confirm(Reservation r, Instant now) {
        jdbc.sql("UPDATE reservation SET status = 'CONFIRMED', hold_expires_at = NULL, updated_at = ? WHERE id = ?")
                .params(Sql.ts(now), r.id()).update();
        audit.record(Actor.paymentProvider(), "RESERVATION_CONFIRMED", Target.RESERVATION, r.id(), now,
                Map.of("previous_status", r.status().name()));
        notifier.queue(r.id(), MailKind.PAYMENT_COMPLETED, Mails.paymentCompleted(reservations.get(r.id())));
    }

    private void refundAll(Reservation r, Payments.Payment payment, RefundReason reason, Instant now) {
        audit.record(Actor.system(), "UNACCEPTABLE_PAYMENT_REFUNDED", Target.RESERVATION, r.id(), now,
                Map.of("payment_id", payment.id(), "reason", reason.name(), "amount_yen", payment.amountYen()));
        refunds.request(payment.id(), payment.amountYen(), reason, null, Actor.system(), now);
    }
}
