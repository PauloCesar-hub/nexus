package com.nexus.api.identity.application.service;

import com.nexus.api.identity.application.command.LoginCommand;
import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.repository.UserRepository;
import com.nexus.api.identity.domain.valueobject.Email;
import com.nexus.api.identity.domain.valueobject.PlainPassword;
import com.nexus.api.shared.domain.DomainValidationException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Authenticates a user and issues an access token.
 *
 * <p>Every failure path - unknown email, wrong password, inactive account -
 * throws the same {@code InvalidCredentialsException}. Do not add a
 * different exception type or message per case; that's exactly the
 * enumeration oracle this is designed to avoid.
 *
 * <p>Not in scope here: rate limiting / brute-force lockout (project brief,
 * section 18 - Rate Limiter - is its own later piece of work).
 */
@Service
public class LoginService {

    private final UserRepository userRepository;
    private final PasswordHasher passwordHasher;
    private final TokenIssuer tokenIssuer;

    /**
     * Hash compared against when there is no real user to check (ROADMAP 1.4).
     * Built through the port at startup - never hard-coded - so it always has
     * the same cost factor as real hashes; raising the BCrypt cost makes the
     * dummy comparison equally slower and the paths stay indistinguishable.
     */
    private final String dummyHash;

    public LoginService(UserRepository userRepository, PasswordHasher passwordHasher, TokenIssuer tokenIssuer) {
        this.userRepository = userRepository;
        this.passwordHasher = passwordHasher;
        this.tokenIssuer = tokenIssuer;
        this.dummyHash = passwordHasher.hash(UUID.randomUUID().toString());
    }

    /**
     * Every rejection path - malformed email, unknown email, inactive user,
     * wrong password - performs exactly ONE password-hash comparison and
     * throws the same exception, so neither the response nor its timing
     * reveals whether an account exists (ROADMAP 1.4: before this, an unknown
     * email answered ~18x faster than a wrong password).
     */
    @Transactional(readOnly = true)
    public AuthenticatedSession handle(LoginCommand command) {
        Optional<User> candidate = parse(command.email()).flatMap(userRepository::findByEmail);
        // NFC, same as at registration: accents typed on another device match.
        PlainPassword password = PlainPassword.forLogin(command.rawPassword());

        // Longer than BCrypt reads: it would compare only the first 72 bytes, so
        // "password + anything" would log in. Never legitimate (registration
        // caps at 72 bytes) - compare against the dummy to keep timing uniform.
        String hashToCheck = password.exceedsHashingLimit()
                ? dummyHash
                : candidate.map(User::passwordHash).orElse(dummyHash);
        boolean passwordMatches = passwordHasher.matches(password.value(), hashToCheck);

        // Inactive accounts are rejected AFTER the comparison and with the same
        // error: "exists but disabled" must look exactly like "does not exist".
        User user = candidate
                .filter(User::isActive)
                .filter(u -> passwordMatches && !password.exceedsHashingLimit())
                .orElseThrow(InvalidCredentialsException::new);

        TokenIssuer.IssuedToken issued = tokenIssuer.issueAccessToken(user);

        return new AuthenticatedSession(
                issued.token(), issued.expiresAt(), user.id().toString(), user.email().value(), user.displayName());
    }

    public record AuthenticatedSession(
            String accessToken, Instant expiresAt, String userId, String email, String displayName) {
    }

    private static Optional<Email> parse(String rawEmail) {
        try {
            return Optional.of(Email.of(rawEmail));
        } catch (DomainValidationException malformed) {
            // Can't match anything - same outcome (and cost) as "not found".
            return Optional.empty();
        }
    }
}
