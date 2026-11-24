package com.nexus.api.identity.application.service;

import com.nexus.api.identity.application.event.EmailVerified;
import com.nexus.api.identity.domain.model.TokenPurpose;
import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.repository.UserRepository;
import com.nexus.api.shared.security.UnauthenticatedException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** E-mail verification (ROADMAP 2.8, ADR-019). */
@Service
public class EmailVerificationService {

    private final UserRepository userRepository;
    private final AccountTokens tokens;
    private final AccountEmails emails;
    private final ApplicationEventPublisher eventPublisher;

    public EmailVerificationService(UserRepository userRepository, AccountTokens tokens, AccountEmails emails,
                                    ApplicationEventPublisher eventPublisher) {
        this.userRepository = userRepository;
        this.tokens = tokens;
        this.emails = emails;
        this.eventPublisher = eventPublisher;
    }

    /** Called by registration, in its transaction: no account, no e-mail. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void start(User user) {
        emails.verification(user, tokens.issue(user.id(), TokenPurpose.EMAIL_VERIFICATION));
    }

    @Transactional
    public void resend(UUID userId) {
        User user = userRepository.findById(userId).filter(User::isActive).orElseThrow(UnauthenticatedException::new);
        if (user.isEmailVerified()) {
            throw new EmailAlreadyVerifiedException();
        }
        if (tokens.recentlyIssued(userId, TokenPurpose.EMAIL_VERIFICATION)) {
            return;   // cooldown (ADR-023): the link from a moment ago is still valid
        }
        start(user);
    }

    @Transactional
    public void verify(String rawToken) {
        UUID userId = tokens.consume(rawToken, TokenPurpose.EMAIL_VERIFICATION);
        userRepository.findById(userId).filter(User::isActive).orElseThrow(InvalidAccountTokenException::new);
        userRepository.markEmailVerified(userId);
        eventPublisher.publishEvent(new EmailVerified(userId, Instant.now()));
    }
}
