package com.nexus.api.shared.infrastructure.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

class OutageLogTest {

    private final Logger log = mock(Logger.class);
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-27T10:00:00Z"));
    private final Clock clock = new Clock() {
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    };
    private final OutageLog outage = new OutageLog(log, "outbox: broker", clock);

    @Test
    void manyFailuresOneWarnThenOneInfoWithLengthAndCount() {
        for (int i = 0; i < 1_000; i++) {
            outage.failed(new IllegalStateException("x"));
        }
        assertThat(outage.inOutage()).isTrue();
        now.set(now.get().plusSeconds(61));
        outage.succeeded();
        outage.succeeded();

        verify(log, times(1)).warn(anyString(), eq("outbox: broker"), eq("IllegalStateException"));
        verify(log, times(1)).info(anyString(), eq("outbox: broker"), eq(61L), eq(1_000L));
        assertThat(outage.inOutage()).isFalse();
    }

    @Test
    void successWithoutAnOutageLogsNothing() {
        outage.succeeded();
        verifyNoInteractions(log);
    }

    @Test
    void aSecondOutageIsLoggedAgainWithItsOwnCount() {
        outage.failed(new IllegalStateException("x"));
        outage.succeeded();
        outage.failed(new IllegalStateException("x"));
        outage.failed(new IllegalStateException("x"));
        outage.succeeded();

        verify(log, times(2)).warn(anyString(), eq("outbox: broker"), eq("IllegalStateException"));
        verify(log, times(1)).info(anyString(), eq("outbox: broker"), eq(0L), eq(1L));
        verify(log, times(1)).info(anyString(), eq("outbox: broker"), eq(0L), eq(2L));
    }
}
