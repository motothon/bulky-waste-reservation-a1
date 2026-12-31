package jp.kakuu.bulkywaste.infrastructure.mail;

import jp.kakuu.bulkywaste.application.mail.MailGateway;
import jp.kakuu.bulkywaste.application.mail.MailSendResult;
import jp.kakuu.bulkywaste.application.mail.OutgoingMail;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
public class SmtpMailGateway implements MailGateway {

    private final JavaMailSender sender;
    private final String from;

    public SmtpMailGateway(JavaMailSender sender, @Value("${app.mail.from}") String from) {
        this.sender = sender;
        this.from = from;
    }

    @Override
    public MailSendResult send(OutgoingMail mail) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(mail.to());
        message.setSubject(mail.subject());
        message.setText(mail.body());
        try {
            sender.send(message);
            return new MailSendResult.Sent();
        } catch (MailException e) {
            return new MailSendResult.Failed(e.getMessage() == null ? e.getClass().getName() : e.getMessage());
        }
    }
}
