package jp.kakuu.bulkywaste.application.mail;

/** 送信の結果。Failed は mail_log.status = 'FAILED' と error_message に写す。 */
public sealed interface MailSendResult {

    record Sent() implements MailSendResult {
    }

    record Failed(String errorMessage) implements MailSendResult {
    }
}
