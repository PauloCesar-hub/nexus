package com.nexus.api.organization.domain.valueobject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SlugTest {

    @Test
    void acceptsWellFormedSlug() {
        assertThat(Slug.of("Acme-Corp").value()).isEqualTo("acme-corp");
    }

    @Test
    void rejectsBlank() {
        assertThatThrownBy(() -> Slug.of("  ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsTooShort() {
        assertThatThrownBy(() -> Slug.of("ab")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsConsecutiveHyphens() {
        assertThatThrownBy(() -> Slug.of("acme--corp")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsLeadingOrTrailingHyphen() {
        assertThatThrownBy(() -> Slug.of("-acme")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Slug.of("acme-")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnderscoresAndSpaces() {
        assertThatThrownBy(() -> Slug.of("acme_corp")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Slug.of("acme corp")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void equalsIsValueBased() {
        assertThat(Slug.of("acme")).isEqualTo(Slug.of("ACME"));
    }
}
