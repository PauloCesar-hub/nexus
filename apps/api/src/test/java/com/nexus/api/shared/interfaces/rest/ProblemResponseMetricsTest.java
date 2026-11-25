package com.nexus.api.shared.interfaces.rest;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** ADR-048: every error body is counted by status and code; a malformed code cannot become a new label value. */
class ProblemResponseMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @BeforeEach
    void attach() {
        Metrics.addRegistry(registry);
    }

    @AfterEach
    void detach() {
        Metrics.removeRegistry(registry);
    }

    private double count(String status, String code) {
        var c = registry.find("nexus.api.errors").tag("status", status).tag("code", code).counter();
        return c == null ? 0 : c.count();
    }

    @Test
    void countsByStatusAndCode() {
        ProblemResponse.of(HttpStatus.CONFLICT, "version_conflict", "m");
        ProblemResponse.of(HttpStatus.CONFLICT, "version_conflict", "m");
        ProblemResponse.of(HttpStatus.UNAUTHORIZED, "invalid_credentials", "m");
        assertThat(count("409", "version_conflict")).isEqualTo(2);
        assertThat(count("401", "invalid_credentials")).isEqualTo(1);
    }

    @Test
    void anythingNotShapedLikeACodeIsOther() {
        ProblemResponse.of(HttpStatus.BAD_REQUEST, "Bad Code!", "m");
        ProblemResponse.of(HttpStatus.BAD_REQUEST, "1c3e8a20-1b2c-4d5e-8f90-123456789abc", "m");
        ProblemResponse.of(HttpStatus.BAD_REQUEST, null, "m");
        assertThat(count("400", "other")).isEqualTo(3);
        // The global registry is shared by the JVM (other tests' counters show up here too): the property is
        // that NO code label outside the code shape exists - not a count of counters.
        assertThat(registry.find("nexus.api.errors").counters()).allSatisfy(c ->
                assertThat(c.getId().getTag("code")).matches("[a-z_]{1,40}"));
    }
}
