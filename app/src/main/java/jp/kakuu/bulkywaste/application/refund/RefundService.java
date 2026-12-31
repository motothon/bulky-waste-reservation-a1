package jp.kakuu.bulkywaste.application.refund;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import jp.kakuu.bulkywaste.application.audit.AuditTrail;
import jp.kakuu.bulkywaste.application.audit.AuditTrail.Target;
import jp.kakuu.bulkywaste.application.mail.MailKind;
import jp.kakuu.bulkywaste.application.mail.Mails;
import jp.kakuu.bulkywaste.application.mail.Notifier;
import jp.kakuu.bulkywaste.application.payment.PaymentGateway;
import jp.kakuu.bulkywaste.application.payment.PaymentGateway.RefundResult;
import jp.kakuu.bulkywaste.application.reservation.Reservation;
import jp.kakuu.bulkywaste.application.reservation.Reservations;
import jp.kakuu.bulkywaste.application.support.Actor;
import jp.kakuu.bulkywaste.application.support.AfterCommit;
import jp.kakuu.bulkywaste.application.support.Sql;
import jp.kakuu.bulkywaste.domain.reservation.RefundReason;
import jp.kakuu.bulkywaste.domain.reservation.RuleViolation;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 返金（4.2・Q-6・別紙4）。request_id を先に DB へ残し（REQUESTED）、取引の確定後に決済会社へ送る。
 * 返事が無ければ同じ request_id で送り直す（二重には返金されない）。返金済みを確かめてからメールを送る。
 * 支払ごとの返金の累計が支払額を超えないことは DB の制約が守る。
 */
@Service
public class RefundService {

    private record Pending(long id, UUID requestId, int amountYen, String providerPaymentId, long reservationId, int attempts,
            String reason) {
    }

    private final JdbcClient jdbc;
    private final PaymentGateway gateway;
    private final AuditTrail audit;
    private final Notifier notifier;
    private final Reservations reservations;
    private final Clock clock;
    private final AfterCommit afterCommit;
    private final TransactionTemplate newTx;
    private final int attentionAfterAttempts;

    public RefundService(JdbcClient jdbc, PaymentGateway gateway, AuditTrail audit, Notifier notifier, Reservations reservations,
            Clock clock, PlatformTransactionManager txManager, AfterCommit afterCommit,
            @Value("${app.refund.attention-after-attempts:5}") int attention) {
        this.afterCommit = afterCommit;
        this.jdbc = jdbc;
        this.gateway = gateway;
        this.audit = audit;
        this.notifier = notifier;
        this.reservations = reservations;
        this.clock = clock;
        this.newTx = new TransactionTemplate(txManager);
        this.newTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.attentionAfterAttempts = attention;
    }

    /** 呼び出し側の取引の中で返金を記録する。送るのは取引の確定後。返せる残りを超えると REFUND_EXCEEDS_PAID。 */
    public long request(long paymentId, int amountYen, RefundReason reason, String note, Actor actor, Instant now) {
        long id;
        try {
            id = jdbc.sql("""
                    INSERT INTO refund (payment_id, request_id, amount_yen, status, reason, reason_note, requested_by_user_id,
                        requested_at)
                    VALUES (?, ?, ?, 'REQUESTED', ?, ?, ?, ?) RETURNING id
                    """).params(paymentId, UUID.randomUUID(), amountYen, reason.name(), note, actor.userId(), Sql.ts(now))
                    .query(Long.class).single();
        } catch (DataIntegrityViolationException e) {
            if (Sql.violated(e, "payment_refund_within_amount")) {
                throw new RuleViolation(RuleViolation.Reason.REFUND_EXCEEDS_PAID);
            }
            throw e;
        }
        audit.record(actor, "REFUND_REQUESTED", Target.REFUND, id, now,
                Map.of("payment_id", paymentId, "amount_yen", amountYen, "reason", reason.name()));
        afterCommit.run(() -> process(id));
        return id;
    }

    /** 確かめられていない返金を送り直す（数十秒ごと）。 */
    public void retryPending() {
        List<Long> ids = jdbc.sql("SELECT id FROM refund WHERE status = 'REQUESTED' ORDER BY requested_at LIMIT 50")
                .query(Long.class).list();
        ids.forEach(this::process);
    }

    /** 1 件を送り、結果を残す。ほかの処理が同じ返金を送っている途中なら何もしない。 */
    public void process(long refundId) {
        newTx.executeWithoutResult(s -> {
            Pending p = jdbc.sql("""
                    SELECT r.id, r.request_id, r.amount_yen, r.attempt_count, r.reason, p.provider_payment_id, p.reservation_id
                      FROM refund r JOIN payment p ON p.id = r.payment_id
                     WHERE r.id = ? AND r.status = 'REQUESTED'
                       FOR UPDATE OF r SKIP LOCKED
                    """).param(refundId)
                    .query((rs, n) -> new Pending(rs.getLong("id"), rs.getObject("request_id", UUID.class), rs.getInt("amount_yen"),
                            rs.getString("provider_payment_id"), rs.getLong("reservation_id"), rs.getInt("attempt_count"),
                            rs.getString("reason")))
                    .optional().orElse(null);
            if (p == null) {
                return;
            }
            RefundResult result = gateway.refund(p.providerPaymentId(), p.amountYen(), p.requestId());
            Instant now = clock.instant();
            int attempts = p.attempts() + 1;
            switch (result) {
                case RefundResult.Succeeded ok -> {
                    jdbc.sql("""
                            UPDATE refund SET status = 'SUCCEEDED', verified_at = ?, provider_refund_id = ?, attempt_count = ?,
                                last_error = NULL, needs_attention = false
                             WHERE id = ?
                            """).params(Sql.ts(now), ok.refundId(), attempts, p.id()).update();
                    audit.record(Actor.paymentProvider(), "REFUND_SUCCEEDED", Target.REFUND, p.id(), now,
                            Map.of("amount_yen", p.amountYen(), "attempts", attempts));
                    Reservation r = reservations.get(p.reservationId());
                    notifier.queue(r.id(), MailKind.REFUNDED, Mails.refunded(r, p.amountYen()));
                }
                case RefundResult.Rejected no -> {
                    jdbc.sql("""
                            UPDATE refund SET status = 'FAILED', attempt_count = ?, last_error = ?, needs_attention = true
                             WHERE id = ?
                            """).params(attempts, "HTTP " + no.httpStatus() + " " + no.detail(), p.id()).update();
                    audit.record(Actor.paymentProvider(), "REFUND_REJECTED", Target.REFUND, p.id(), now,
                            Map.of("http_status", no.httpStatus(), "attempts", attempts));
                }
                case RefundResult.Unknown unknown -> {
                    jdbc.sql("UPDATE refund SET attempt_count = ?, last_error = ?, needs_attention = ? WHERE id = ?")
                            .params(attempts, unknown.detail(), attempts >= attentionAfterAttempts, p.id()).update();
                    audit.record(Actor.system(), "REFUND_UNCONFIRMED", Target.REFUND, p.id(), now, Map.of("attempts", attempts));
                }
            }
        });
    }
}
