package com.nexus.api.project.domain.valueobject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.shared.domain.DomainValidationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** ADR-074: people paste commands built from this value into a terminal. */
class RepositoryUrlTest {

    @ParameterizedTest
    @CsvSource({
            "https://github.com/owner/name, https://github.com/owner/name",
            "https://GitHub.com/Owner/Name.git/, https://github.com/Owner/Name",
            "git@github.com:owner/name.git, https://github.com/owner/name",
            "ssh://git@gitlab.example.com/group/sub/name.git, https://gitlab.example.com/group/sub/name",
            "https://github.com/owner/.github, https://github.com/owner/.github",
            "https://github.com/owner/name.git.git, https://github.com/owner/name",
            "'  https://github.com/owner/name  ', https://github.com/owner/name"})
    void acceptsTheUsualFormsAndStoresOneOfThem(String raw, String stored) {
        RepositoryUrl url = RepositoryUrl.of(raw);

        assertThat(url.value()).isEqualTo(stored);
        assertThat(RepositoryUrl.of(url.value())).as("reading it back from the database").isEqualTo(url);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "", "https://github.com/owner", "http://github.com/owner/name", "javascript:alert(1)//a/b",
            "https://github.com/owner/name;rm", "https://github.com/owner/$(id)", "https://github.com/owner/`id`",
            "https://github.com/owner/name|sh", "https://github.com/owner/name&sh", "https://github.com/owner/na me",
            "https://github.com/owner/name\nid", "https://github.com/owner/'name'", "https://github.com/owner/%0aid",
            "https://github.com/owner/-u", "https://github.com/--upload-pack/name", "git@-oProxyCommand:owner/name",
            "git@host.-x.com:owner/name", "ssh://root@github.com/owner/name", "ext::sh -c id/a/b",
            "https://user:token@github.com/owner/name", "https://token@github.com/owner/name",
            "https://github.com:8443/owner/name", "https://github.com/owner/name?x=1", "https://github.com/owner/name#x",
            "https://github.com/owner/..", "https://github.com/../name", "https://github.com/owner//name",
            "https://github.com/owner/.git", "https://localhost/owner/name", "https://g\u0456thub.com/owner/name"})
    void refusesAnythingElse(String raw) {
        assertThatThrownBy(() -> RepositoryUrl.of(raw)).isInstanceOf(DomainValidationException.class)
                .hasMessageNotContaining("token@");
    }

    @Test
    void theStoredFormNeverOutgrowsItsColumn() {
        String name = "n".repeat(300 - "https://a.co/o/".length());
        assertThat(RepositoryUrl.of("https://a.co/o/" + name).value()).hasSize(300);
        assertThatThrownBy(() -> RepositoryUrl.of("git@a.co:o/" + name + "n")).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> RepositoryUrl.of("https://a.co/o/" + "n/".repeat(100_000)))
                .isInstanceOf(DomainValidationException.class);
    }
}
