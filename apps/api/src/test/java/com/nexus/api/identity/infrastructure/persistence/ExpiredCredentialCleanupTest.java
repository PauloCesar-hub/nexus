package com.nexus.api.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.nexus.api.shared.config.RuntimeRoles;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;

class ExpiredCredentialCleanupTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ExpiredCredentialCleanup cleanup = new ExpiredCredentialCleanup(jdbc, new RuntimeRoles("worker"),
            new SimpleMeterRegistry(), true, Duration.ofMinutes(15));

    @Test
    void anUnavailableDatabaseIsLeftForTheNextRun() {
        when(jdbc.update(anyString(), any(Object[].class)))
                .thenThrow(new CannotGetJdbcConnectionException("down", new java.sql.SQLException("down", "08001")));
        assertThatCode(cleanup::scheduled).doesNotThrowAnyException();
    }

    @Test
    void aBugIsNotHiddenAsAnOutage() {
        when(jdbc.update(anyString(), any(Object[].class))).thenThrow(new IllegalStateException("bug"));
        assertThatThrownBy(cleanup::scheduled).isInstanceOf(IllegalStateException.class);
    }
}
