package com.nexus.api.identity.application.service;

import com.nexus.api.identity.domain.model.LoginAttempts;
import com.nexus.api.identity.domain.repository.LoginThrottleRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Per-account login throttle (ROADMAP 3.4, ADR-023): at most
 * {@code max-attempts} per {@code window} for one e-mail.
 *
 * <ul>
 *   <li>An attempt is counted BEFORE the password is checked, atomically, so a
 *       burst of N parallel guesses gets at most {@code max-attempts}
 *       password comparisons - not N.</li>
 *   <li>Counted in its OWN transaction, BEFORE the login transaction opens
 *       ({@link ThrottledLogin}): a failed login rolls back, the count must
 *       survive that - and never nest it inside another transaction (two pool
 *       connections per request; a burst deadlocks the pool).</li>
 *   <li>Blocked = returned, never thrown, from here: throwing would roll the
 *       count back too.</li>
 *   <li>Keyed by the normalized e-mail as typed, account or not: no
 *       enumeration through 429s.</li>
 * </ul>
 */
@Service
public class LoginThrottle {

    private static final int MAX_KEY_LENGTH = 320;

    private final LoginThrottleRepository repository;
    private final int maxAttempts;
    private final Duration window;

    public LoginThrottle(LoginThrottleRepository repository,
                         @Value("${nexus.security.login-throttle.max-attempts:5}") int maxAttempts,
                         @Value("${nexus.security.login-throttle.window:15m}") Duration window) {
        if (maxAttempts < 1 || window.isNegative() || window.isZero()) {
            throw new IllegalStateException("nexus.security.login-throttle: max-attempts >= 1 and a positive window");
        }
        this.repository = repository;
        this.maxAttempts = maxAttempts;
        this.window = window;
    }

    /** Counts the attempt. Present = blocked, with how long until the window ends. */
    @Transactional(propagation = Propagation.NEVER)   // see ThrottledLogin: must not nest
    public Optional<Duration> acquire(String rawEmail) {
        LoginAttempts attempts = repository.record(key(rawEmail), window);
        if (attempts.count() <= maxAttempts) {
            return Optional.empty();
        }
        Duration left = Duration.between(Instant.now(), attempts.windowStartedAt().plus(window));
        return Optional.of(left.isNegative() ? Duration.ZERO : left);
    }

    /** A successful login (or password reset) starts from zero. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void clear(String rawEmail) {
        repository.clear(key(rawEmail));
    }

    static String key(String rawEmail) {
        String key = rawEmail == null ? "" : rawEmail.strip().toLowerCase(Locale.ROOT);
        return key.length() > MAX_KEY_LENGTH ? key.substring(0, MAX_KEY_LENGTH) : key;
    }
}
