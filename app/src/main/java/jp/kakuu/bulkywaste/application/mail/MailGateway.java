package jp.kakuu.bulkywaste.application.mail;

/** メールを 1 通送る口。送れなかったときは例外ではなく {@link MailSendResult.Failed} を返す（依頼書 5.1）。 */
public interface MailGateway {

    MailSendResult send(OutgoingMail mail);
}
