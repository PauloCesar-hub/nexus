package com.nexus.api.shared.infrastructure.openapi;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** ADR-051: every contract change bumps the version; removing an operation bumps the MAJOR. */
class ContractVersioningTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static JsonNode spec(String version, String... paths) {
        StringBuilder p = new StringBuilder();
        for (String path : paths) {
            p.append(p.isEmpty() ? "" : ",").append('"').append(path).append("\":{\"get\":{}}");
        }
        return JSON.readTree("{\"info\":{\"version\":\"" + version + "\"},\"paths\":{" + p + "}}");
    }

    @Test
    void aChangeWithoutANewVersionIsRefused() {
        assertThatThrownBy(() -> OpenApiContractIntegrationTest.assertVersionBumped(spec("1.0.0", "/a"),
                spec("1.0.0", "/a", "/b"))).isInstanceOf(AssertionError.class);
    }

    @Test
    void anAdditionNeedsOnlyANewVersion() {
        assertThatCode(() -> OpenApiContractIntegrationTest.assertVersionBumped(spec("1.0.0", "/a"),
                spec("1.1.0", "/a", "/b"))).doesNotThrowAnyException();
    }

    @Test
    void aRemovalNeedsANewMajor() {
        assertThatThrownBy(() -> OpenApiContractIntegrationTest.assertVersionBumped(spec("1.0.0", "/a", "/b"),
                spec("1.1.0", "/a"))).isInstanceOf(AssertionError.class).hasMessageContaining("GET /b");
        assertThatCode(() -> OpenApiContractIntegrationTest.assertVersionBumped(spec("1.4.0", "/a", "/b"),
                spec("2.0.0", "/a"))).doesNotThrowAnyException();
    }
}
