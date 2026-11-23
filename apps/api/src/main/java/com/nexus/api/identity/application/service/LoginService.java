package com.nexus.api.identity.application.service;

import com.nexus.api.identity.application.command.LoginCommand;
import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.repository.UserRepository;
import com.nexus.api.identity.domain.valueobject.Email;
import java.time.Instant;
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

    public LoginService(UserRepository userRepository, PasswordHasher passwordHasher, TokenIssuer tokenIssuer) {
        this.userRepository = userRepository;
        this.passwordHasher = passwordHasher;
        this.tokenIssuer = tokenIssuer;
    }

    @Transactional(readOnly = true)
    public AuthenticatedSession handle(LoginCommand command) {
        Email email;
        try {
            email = Email.of(command.email());
        } catch (IllegalArgumentException malformed) {
            // Malformed email can't match anything - same outcome as "not found".
            throw new InvalidCredentialsException();
        }

        User user = userRepository.findByEmail(email)
                .filter(User::isActive)
                .orElseThrow(InvalidCredentialsException::new);

        if (!passwordHasher.matches(command.rawPassword(), user.passwordHash())) {
            throw new InvalidCredentialsException();
        }

        TokenIssuer.IssuedToken issued = tokenIssuer.issueAccessToken(user);

        return new AuthenticatedSession(
                issued.token(), issued.expiresAt(), user.id().toString(), user.email().value(), user.displayName());
    }

    public record AuthenticatedSession(
            String accessToken, Instant expiresAt, String userId, String email, String displayName) {
    }
}
