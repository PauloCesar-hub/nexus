package com.nexus.api.shared.infrastructure.mail;

import com.nexus.api.shared.application.mail.MailDeliveryException;
import com.nexus.api.shared.application.mail.MailMessage;
import com.nexus.api.shared.application.mail.MailSender;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/** {@link MailSender} over SMTP (Mailpit locally and in tests, a real relay in production). */
@Component
public class SmtpMailSender implements MailSender {

    private final JavaMailSender javaMailSender;
    private final String from;

    public SmtpMailSender(JavaMailSender javaMailSender, @Value("${nexus.mail.from}") String from) {
        this.javaMailSender = javaMailSender;
        this.from = from;
    }

    @Override
    public void send(MailMessage message) {
        SimpleMailMessage mail = new SimpleMailMessage();
        mail.setFrom(from);
        mail.setTo(message.to());
        mail.setSubject(message.subject());
        mail.setText(message.body());
        try {
            javaMailSender.send(mail);
        } catch (MailException failure) {
            throw new MailDeliveryException("SMTP delivery failed", failure);
        }
    }
}
