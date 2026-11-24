package com.nexus.api.identity.domain.repository;

import com.nexus.api.identity.domain.model.LoginAttempts;
import java.time.Duration;

/** Per-account login attempt counters (ADR-023). */
public interface LoginThrottleRepository {

    /**
     * ONE atomic statement: counts this attempt, starting a new window if the
     * previous one is older than {@code window}. Concurrent attempts each get a
     * distinct count - no read-then-write race.
     */
    LoginAttempts record(String emailKey, Duration window);

    void clear(String emailKey);
}
