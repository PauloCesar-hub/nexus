package com.nexus.api.identity.application.service;

import com.nexus.api.identity.application.command.LoginCommand;
import com.nexus.api.identity.application.service.LoginService.AuthenticatedSession;
import org.springframework.stereotype.Service;

/**
 * {@code POST /auth/login} entry point (ADR-023): count the attempt, THEN log in.
 *
 * <p>Deliberately NOT {@code @Transactional}. The throttle commits in its own
 * transaction (the count must survive a failed login's rollback); calling it
 * from INSIDE the login transaction made every request hold two pool
 * connections at once, and a burst of 20 logins deadlocked a 10-connection
 * pool (found by {@code LoginThrottleIntegrationTest}). Sequential, each
 * request holds at most one connection at a time.
 *
 * <p>Blocked costs no lookup and no BCrypt, for known and unknown e-mails alike.
 */
@Service
public class ThrottledLogin {

    private final LoginThrottle throttle;
    private final LoginService loginService;

    public ThrottledLogin(LoginThrottle throttle, LoginService loginService) {
        this.throttle = throttle;
        this.loginService = loginService;
    }

    public AuthenticatedSession handle(LoginCommand command) {
        throttle.acquire(command.email()).ifPresent(retryAfter -> {
            throw new TooManyLoginAttemptsException(retryAfter);
        });
        return loginService.handle(command);
    }
}
