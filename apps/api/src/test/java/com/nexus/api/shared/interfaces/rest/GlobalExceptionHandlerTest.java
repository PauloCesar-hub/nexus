package com.nexus.api.shared.interfaces.rest;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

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
}
