package com.nexus.api.project.domain.valueobject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ProjectKeyTest {

    @Test
    void acceptsWellFormedKeyAndUppercasesIt() {
        assertThat(ProjectKey.of("nexus").value()).isEqualTo("NEXUS");
    }

    @Test
    void rejectsBlank() {
        assertThatThrownBy(() -> ProjectKey.of("  ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsSingleCharacter() {
        assertThatThrownBy(() -> ProjectKey.of("A")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsStartingWithADigit() {
        assertThatThrownBy(() -> ProjectKey.of("1ABC")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsHyphensOrSpaces() {
        assertThatThrownBy(() -> ProjectKey.of("NE-XUS")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ProjectKey.of("NE XUS")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsUpToTenCharacters() {
        assertThat(ProjectKey.of("ABCDEFGHIJ").value()).hasSize(10);
        assertThatThrownBy(() -> ProjectKey.of("ABCDEFGHIJK")).isInstanceOf(IllegalArgumentException.class);
    }
}
