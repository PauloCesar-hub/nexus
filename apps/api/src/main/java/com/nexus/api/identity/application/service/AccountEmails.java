package com.nexus.api.identity.application.service;

import com.nexus.api.identity.domain.model.User;
import com.nexus.api.shared.application.mail.MailMessage;
import com.nexus.api.shared.application.mail.TransactionalMailer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * The account e-mails' wording and links (ADR-019). Plain text; sent after commit.
 *
 * <p>The secret goes in the link's FRAGMENT ({@code #token=}): browsers never send it, so it
 * cannot end up in the access logs of the ingress or of the web client (ADR-057).
 */
@Service
public class AccountEmails {

    private final TransactionalMailer mailer;
    private final String baseUrl;

    public AccountEmails(TransactionalMailer mailer, @Value("${nexus.app.base-url}") String baseUrl) {
        this.mailer = mailer;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    public void verification(User user, String token) {
        mailer.sendAfterCommit(new MailMessage(user.email().value(), "Confirm your e-mail address",
                "Hi " + user.displayName() + ",\n\n"
                        + "Confirm your e-mail address for Nexus:\n\n"
                        + baseUrl + "/verify-email#token=" + token + "\n\n"
                        + "The link is valid for 24 hours. If you did not create an account, ignore this e-mail.\n"));
    }

    public void passwordReset(User user, String token) {
        mailer.sendAfterCommit(new MailMessage(user.email().value(), "Reset your password",
                "Hi " + user.displayName() + ",\n\n"
                        + "Someone asked to reset your Nexus password. To choose a new one:\n\n"
                        + baseUrl + "/reset-password#token=" + token + "\n\n"
                        + "The link is valid for 30 minutes and works once. If it was not you, ignore this e-mail;"
                        + " your password has not changed.\n"));
    }

    public void passwordChanged(User user) {
        mailer.sendAfterCommit(new MailMessage(user.email().value(), "Your password was changed",
                "Hi " + user.displayName() + ",\n\n"
                        + "Your Nexus password was just changed. If it was not you, reset it now at "
                        + baseUrl + "/forgot-password and contact your administrator.\n"));
    }
}
