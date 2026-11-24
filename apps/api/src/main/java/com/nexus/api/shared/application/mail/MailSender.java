package com.nexus.api.shared.application.mail;

/**
 * Port for delivering e-mail (ADR-019). Implemented over SMTP in
 * {@code shared.infrastructure.mail}; tests point it at Mailpit.
 *
 * <p>Application code should not call this directly inside a transaction -
 * use {@link TransactionalMailer}, which sends only after commit.
 */
public interface MailSender {

    /** Delivers synchronously; throws {@link MailDeliveryException} on failure. */
    void send(MailMessage message);
}
