package jp.kakuu.bulkywaste.application.mail;

/** 送るメールの種類（5.1）。DB の mail_log.kind と同じ値。 */
public enum MailKind { APPLICATION_RECEIVED, PAYMENT_COMPLETED, CHANGED, CANCELLED, REFUNDED }
