package com.nexus.api.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class FixedWindowCounterTest {

    private static final Duration MINUTE = Duration.ofMinutes(1);
    private static final Instant T0 = Instant.parse("2026-11-24T12:00:00Z");

    @Test
    void allowsUpToTheLimitThenReportsTheRemainingWindow() {
        FixedWindowCounter counter = new FixedWindowCounter(100);
        for (int i = 0; i < 3; i++) {
            assertThat(counter.acquire("k", 3, MINUTE, T0.plusSeconds(i))).isEmpty();
        }
        assertThat(counter.acquire("k", 3, MINUTE, T0.plusSeconds(20))).hasValue(40);
    }

    @Test
    void aNewWindowStartsFresh() {
        FixedWindowCounter counter = new FixedWindowCounter(100);
        for (int i = 0; i < 4; i++) {
            counter.acquire("k", 3, MINUTE, T0);
        }
        assertThat(counter.acquire("k", 3, MINUTE, T0.plus(MINUTE))).isEmpty();
    }

    @Test
    void keysAreIndependent() {
        FixedWindowCounter counter = new FixedWindowCounter(100);
        counter.acquire("a", 1, MINUTE, T0);
        assertThat(counter.acquire("a", 1, MINUTE, T0)).isPresent();
        assertThat(counter.acquire("b", 1, MINUTE, T0)).isEmpty();
    }

    @Test
    void cleanupUsesEachKeysOwnExpiration() {
        FixedWindowCounter counter = new FixedWindowCounter(2);
        Duration hour = Duration.ofHours(1);
        counter.acquire("register", 1, hour, T0);
        counter.acquire("old-login", 1, MINUTE, T0);

        Instant later = T0.plusSeconds(61);
        assertThat(counter.acquire("new-login", 1, MINUTE, later)).isEmpty();
        assertThat(counter.acquire("register", 1, hour, later)).hasValue(3539);
    }

    @Test
    void memoryIsBoundedExpiredKeysAreEvictedAndANewKeyFailsOpenWhenFull() {
        FixedWindowCounter counter = new FixedWindowCounter(2);
        counter.acquire("a", 1, MINUTE, T0);
        counter.acquire("b", 1, MINUTE, T0);
        assertThat(counter.acquire("c", 0, MINUTE, T0)).isEmpty();   // full of live keys: let through
        assertThat(counter.size()).isEqualTo(2);
        assertThat(counter.acquire("c", 1, MINUTE, T0.plus(MINUTE))).isEmpty();   // a, b expired -> evicted
        assertThat(counter.size()).isEqualTo(1);
    }
}
