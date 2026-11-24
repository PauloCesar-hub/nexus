/**
 * Outgoing e-mail port (ADR-019). Application code depends on
 * {@link com.nexus.api.shared.application.mail.MailSender} only; SMTP lives in
 * {@code shared.infrastructure.mail}.
 */
package com.nexus.api.shared.application.mail;
