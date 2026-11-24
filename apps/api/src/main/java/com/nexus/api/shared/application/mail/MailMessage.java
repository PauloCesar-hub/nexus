package com.nexus.api.shared.application.mail;

/**
 * A plain-text e-mail. Bodies may carry one-time links, so {@code toString()}
 * never prints the body or the recipient.
 */
public record MailMessage(String to, String subject, String body) {

    public MailMessage {
        if (to == null || to.isBlank() || subject == null || body == null) {
            throw new IllegalArgumentException("to, subject and body are required");
        }
    }

    @Override
    public String toString() {
        return "MailMessage[subject=" + subject + "]";   // never the recipient or the (secret-bearing) body
    }
}
