package com.nexus.api.project.domain.valueobject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.shared.domain.DomainValidationException;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class ProjectKeyTest {

    @Test
    void acceptsWellFormedKeyAndUppercasesIt() {
        assertThat(ProjectKey.of("nexus").value()).isEqualTo("NEXUS");
    }

    @Test
    void rejectsBlank() {
        assertThatThrownBy(() -> ProjectKey.of("  ")).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void rejectsSingleCharacter() {
        assertThatThrownBy(() -> ProjectKey.of("A")).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void rejectsStartingWithADigit() {
        assertThatThrownBy(() -> ProjectKey.of("1ABC")).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void rejectsHyphensOrSpaces() {
        assertThatThrownBy(() -> ProjectKey.of("NE-XUS")).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> ProjectKey.of("NE XUS")).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void acceptsUpToTenCharacters() {
        assertThat(ProjectKey.of("ABCDEFGHIJ").value()).hasSize(10);
        assertThatThrownBy(() -> ProjectKey.of("ABCDEFGHIJK")).isInstanceOf(DomainValidationException.class);
    }

    /** With the default locale, Turkish rules change the letter i, and a valid value is refused. */
    @Test
    void normalizesTheSameWayUnderATurkishDefaultLocale() {
        Locale original = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        try {
            assertThat(ProjectKey.of("infra").value()).isEqualTo("INFRA");
        } finally {
            Locale.setDefault(original);
        }
    }
}
