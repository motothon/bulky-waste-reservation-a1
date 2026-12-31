package jp.kakuu.bulkywaste.application.mail;

import java.time.Clock;
import jp.kakuu.bulkywaste.application.support.AfterCommit;
import jp.kakuu.bulkywaste.application.support.Sql;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * メールを mail_log に残してから、取引が確定した後に送る（5.1）。送れなかったら FAILED とエラーを残し、
 * 申込や返金は取り消さない。職員の一覧と詳細に「メール未送信」として出る。
 */
@Component
public class Notifier {

    private final JdbcClient jdbc;
    private final MailGateway gateway;
    private final Clock clock;
    private final AfterCommit afterCommit;
    private final TransactionTemplate newTx;

    public Notifier(JdbcClient jdbc, MailGateway gateway, Clock clock, PlatformTransactionManager txManager,
            AfterCommit afterCommit) {
        this.afterCommit = afterCommit;
        this.jdbc = jdbc;
        this.gateway = gateway;
        this.clock = clock;
        this.newTx = new TransactionTemplate(txManager);
        this.newTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void queue(long reservationId, MailKind kind, OutgoingMail mail) {
        long id = jdbc.sql("""
                INSERT INTO mail_log (reservation_id, kind, to_address, subject, status, created_at)
                VALUES (?, ?, ?, ?, 'PENDING', ?) RETURNING id
                """).params(reservationId, kind.name(), mail.to(), mail.subject(), Sql.ts(clock.instant()))
                .query(Long.class).single();
        afterCommit.run(() -> deliver(id, mail));
    }

    private void deliver(long mailLogId, OutgoingMail mail) {
        MailSendResult result = gateway.send(mail);
        String error = result instanceof MailSendResult.Failed f ? f.errorMessage() : null;
        newTx.executeWithoutResult(s -> jdbc.sql("""
                UPDATE mail_log SET status = ?, attempted_at = ?, error_message = ? WHERE id = ?
                """).params(error == null ? "SENT" : "FAILED", Sql.ts(clock.instant()), error, mailLogId).update());
    }
}
