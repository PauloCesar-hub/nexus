package com.nexus.api.shared.interfaces.rest;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.orm.jpa.JpaSystemException;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void unexpectedExceptionBecomesGeneric500WithoutLeakingItsMessage() {
        var response = handler.onUnexpected(
                new IllegalStateException("password=hunter2 at com.nexus.api.secret.Thing"));

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getBody()).containsEntry("error", "internal_error");
        assertThat(response.getBody().toString()).doesNotContain("hunter2").doesNotContain("com.nexus");
    }

    @Test
    void aFullDiskSurfacingAsAJpaSystemExceptionIs503NotABug() {
        // Chaos F4 (ADR-066): Hibernate raised "No space left on device" untranslated -> was a 500.
        var response = handler.onUnexpected(new JpaSystemException(new RuntimeException(
                "could not execute statement [ERROR: could not extend file \"base/1/2\": No space left on device]",
                new SQLException("could not extend file", "53100"))));

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).containsEntry("error", "database_unavailable");
        assertThat(response.getBody().toString()).doesNotContain("No space").doesNotContain("base/");
    }
}
