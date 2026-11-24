package com.nexus.api.identity.domain.model;

import java.time.Instant;

/** Login attempts for one e-mail in the current window (this one included), and when it started (ADR-023). */
public record LoginAttempts(int count, Instant windowStartedAt) {
}
