package com.nexus.api.shared.application.mail;

/** Delivery failed. Never surfaces to an HTTP client: mail is sent after the response's transaction committed. */
public class MailDeliveryException extends RuntimeException {

    public MailDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
