package jp.kakuu.bulkywaste.application.mail;

public record OutgoingMail(String to, String subject, String body) {
}
