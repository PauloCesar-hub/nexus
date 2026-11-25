package com.nexus.api.deployment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.shared.domain.DomainValidationException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class EnvironmentTest {

    private static final Instant T0 = Instant.parse("2026-11-25T10:00:00Z");

    private static Environment production() {
        return Environment.create(UUID.randomUUID(), UUID.randomUUID(), "production", EnvironmentTier.PRODUCTION, T0);
    }

    @Test
    void namesAreTrimmedAndLowerCasedWithTheRootLocale() {
        assertThat(Environment.validName("  Staging-EU ")).isEqualTo("staging-eu");
        assertThat(Environment.validName("QA-2")).isEqualTo("qa-2");
        assertThat(Environment.validName("I")).as("Locale.ROOT, not Turkish dotless i").isEqualTo("i");
        assertThat(Environment.validName("a".repeat(40))).hasSize(40);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "-prod", "prod eu", "prod_eu", "prod.eu", "produção", "a/b", "41chars-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void rejectsNamesThatAreNotIdentifiers(String name) {
        assertThatThrownBy(() -> Environment.validName(name))
                .isInstanceOf(DomainValidationException.class)
                .hasMessageNotContaining(String.valueOf(name).trim().isEmpty() ? "\u0000" : String.valueOf(name));
    }

    @Test
    void theTierIsRequired() {
        assertThatThrownBy(() -> Environment.create(UUID.randomUUID(), UUID.randomUUID(), "dev", null, T0))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void anUpdateChangesOnlyWhatIsGiven() {
        Environment e = production();
        e.update(null, EnvironmentTier.STAGING, T0.plusSeconds(1));
        assertThat(e.name()).isEqualTo("production");
        assertThat(e.tier()).isEqualTo(EnvironmentTier.STAGING);
        assertThat(e.updatedAt()).isEqualTo(T0.plusSeconds(1));
        e.update("Prod-2", null, T0.plusSeconds(2));
        assertThat(e.name()).isEqualTo("prod-2");
        assertThat(e.tier()).isEqualTo(EnvironmentTier.STAGING);
    }

    @Test
    void archiveAndRestoreAreIdempotentAndAnArchivedEnvironmentIsReadOnly() {
        Environment e = production();
        assertThat(e.restore(T0)).isFalse();
        assertThat(e.archive(T0.plusSeconds(1))).isTrue();
        assertThat(e.archive(T0.plusSeconds(2))).isFalse();
        assertThat(e.archivedAt()).isEqualTo(T0.plusSeconds(1));
        assertThatThrownBy(() -> e.update(null, EnvironmentTier.DEVELOPMENT, T0.plusSeconds(3)))
                .isInstanceOf(EnvironmentArchivedException.class);
        assertThat(e.tier()).isEqualTo(EnvironmentTier.PRODUCTION);
        assertThat(e.restore(T0.plusSeconds(4))).isTrue();
        assertThat(e.archived()).isFalse();
    }
}
