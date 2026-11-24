package com.nexus.api.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JwtSecretGuardTest {

    private static final String DEV_SECRET = "dev-only-insecure-secret-do-not-use-in-prod-32bytes+";
    private static final String REAL_SECRET = "k3Jx9vQ2mW7pL4nR8tY1zA6sD0fG5hJ2kL9xC3vB7nM";

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "dev,test"})
    void devSecretIsToleratedOnlyOnDeveloperMachinesAndTests(String profiles) {
        assertThatCode(() -> JwtSecretGuard.check(DEV_SECRET, split(profiles))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "prod", "staging", "docker", "dev,prod", "test,docker"})
    void devSecretRefusesToStartAnywhereElse(String profiles) {
        assertThatThrownBy(() -> JwtSecretGuard.check(DEV_SECRET, split(profiles)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NEXUS_JWT_SECRET")
                .hasMessageNotContaining(DEV_SECRET);   // never print the secret
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "prod", "docker"})
    void realSecretStartsEverywhere(String profiles) {
        assertThatCode(() -> JwtSecretGuard.check(REAL_SECRET, split(profiles))).doesNotThrowAnyException();
    }

    private static String[] split(String profiles) {
        return profiles.isEmpty() ? new String[0] : profiles.split(",");
    }
}
