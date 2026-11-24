package com.nexus.api.identity.application.service;

import com.nexus.api.identity.application.event.ExternalAccountProvisioned;
import com.nexus.api.identity.domain.model.ExternalIdentity;
import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.repository.ExternalIdentityRepository;
import com.nexus.api.identity.domain.repository.UserRepository;
import com.nexus.api.identity.domain.valueobject.Email;
import com.nexus.api.shared.domain.DomainValidationException;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The transactional halves of external sign-in (ADR-021); orchestrated by {@link ExternalSignIn}. */
@Service
public class ExternalIdentityProvisioning {

    private static final Logger log = LoggerFactory.getLogger(ExternalIdentityProvisioning.class);
    private static final int MAX_DISPLAY_NAME = 150;

    private final ExternalIdentityRepository identities;
    private final UserRepository users;
    private final PasswordHasher passwordHasher;
    private final ApplicationEventPublisher eventPublisher;

    public ExternalIdentityProvisioning(ExternalIdentityRepository identities, UserRepository users,
                                        PasswordHasher passwordHasher, ApplicationEventPublisher eventPublisher) {
        this.identities = identities;
        this.users = users;
        this.passwordHasher = passwordHasher;
        this.eventPublisher = eventPublisher;
    }

    /** The linked local user, if this external account was seen before. */
    public record Link(UUID userId, boolean active) {
    }

    @Transactional(readOnly = true)
    public Optional<Link> findLink(String issuer, String subject) {
        return identities.findByIssuerAndSubject(issuer, subject)
                .map(identity -> new Link(identity.userId(),
                        users.findById(identity.userId()).map(User::isActive).orElse(false)));
    }

    /**
     * First sign-in: creates the local user and the link. Empty - and nothing
     * written - when the provider did not verify the address, or when a LOCAL
     * account already owns it: linking by e-mail alone would let whoever
     * controls that address at the provider take over the local account.
     *
     * @throws ExternalIdentityAlreadyLinkedException or {@link EmailAlreadyInUseException}
     *         when a concurrent request won the race (the caller re-reads)
     */
    @Transactional
    public Optional<UUID> provision(ExternalIdentityAssertion assertion) {
        if (!assertion.emailVerified()) {
            log.warn("external sign-in refused: unverified e-mail (issuer {}, subject {})",
                    assertion.issuer(), assertion.subject());
            return Optional.empty();
        }
        Optional<Email> email = parse(assertion.email());
        if (email.isEmpty()) {
            log.warn("external sign-in refused: missing or malformed e-mail (issuer {}, subject {})",
                    assertion.issuer(), assertion.subject());
            return Optional.empty();
        }
        if (users.existsByEmail(email.get())) {
            log.warn("external sign-in refused: a local account already uses that e-mail; explicit linking "
                    + "required (issuer {}, subject {})", assertion.issuer(), assertion.subject());
            return Optional.empty();
        }
        String unusableHash = passwordHasher.hash(OpaqueTokens.generate());   // 256 bits nobody knows, < 72 bytes
        User user = users.save(User.provisionExternal(email.get(), unusableHash, displayName(assertion, email.get())));
        identities.save(ExternalIdentity.link(user.id(), assertion.issuer(), assertion.subject()));
        eventPublisher.publishEvent(new ExternalAccountProvisioned(user.id(), Instant.now()));
        log.info("external sign-in provisioned user {} (issuer {})", user.id(), assertion.issuer());
        return Optional.of(user.id());
    }

    private static String displayName(ExternalIdentityAssertion assertion, Email email) {
        String name = assertion.displayName() == null ? "" : assertion.displayName().strip();
        if (name.isEmpty()) {
            name = email.value().substring(0, email.value().indexOf('@'));
        }
        return name.length() > MAX_DISPLAY_NAME ? name.substring(0, MAX_DISPLAY_NAME) : name;
    }

    private static Optional<Email> parse(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(Email.of(raw.strip().toLowerCase(Locale.ROOT)));
        } catch (DomainValidationException malformed) {
            return Optional.empty();
        }
    }
}
