package com.nexus.api.team.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.shared.domain.DomainValidationException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class TeamTest {

    private static final Instant T0 = Instant.parse("2026-11-25T10:00:00Z");

    private static Team platform() {
        return Team.create(UUID.randomUUID(), " Platform ", " Platform-Core ", "Owns <the> infra", T0);
    }

    @Test
    void nameIsTrimmedSlugNormalizedDescriptionVerbatim() {
        Team t = platform();
        assertThat(t.name()).isEqualTo("Platform");
        assertThat(t.slug()).isEqualTo("platform-core");
        assertThat(t.description()).isEqualTo("Owns <the> infra");
        assertThat(Team.validSlug("I")).as("Locale.ROOT").isEqualTo("i");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "-core", "core team", "core_team", "équipe", "a/b", "x2345678901234567890123456789012345678901"})
    void rejectsSlugs(String slug) {
        assertThatThrownBy(() -> Team.validSlug(slug)).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void nameAndDescriptionLimits() {
        assertThatThrownBy(() -> Team.validName(" ")).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Team.validName("x".repeat(101))).isInstanceOf(DomainValidationException.class);
        assertThat(Team.validDescription("  ")).isNull();
        assertThat(Team.validDescription("x".repeat(1000))).hasSize(1000);
        assertThatThrownBy(() -> Team.validDescription("x".repeat(1001))).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void anUpdateChangesWhatIsGivenAndAnEmptyDescriptionClearsIt() {
        Team t = platform();
        t.update(null, "", T0.plusSeconds(1));
        assertThat(t.name()).isEqualTo("Platform");
        assertThat(t.description()).isNull();
        t.update("SRE", null, T0.plusSeconds(2));
        assertThat(t.name()).isEqualTo("SRE");
        assertThat(t.updatedAt()).isEqualTo(T0.plusSeconds(2));
    }

    @Test
    void archivedTeamsAreReadOnlyAndArchiveRestoreAreIdempotent() {
        Team t = platform();
        assertThat(t.restore(T0)).isFalse();
        assertThat(t.archive(T0.plusSeconds(1))).isTrue();
        assertThat(t.archive(T0.plusSeconds(2))).isFalse();
        assertThatThrownBy(() -> t.update("x", null, T0)).isInstanceOf(TeamArchivedException.class);
        assertThatThrownBy(t::requireActive).isInstanceOf(TeamArchivedException.class);
        assertThat(t.name()).isEqualTo("Platform");
        assertThat(t.restore(T0.plusSeconds(3))).isTrue();
        t.requireActive();
    }
}
