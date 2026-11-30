package com.nexus.api.organization.domain.valueobject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.shared.domain.DomainValidationException;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class SlugTest {

    @Test
    void acceptsWellFormedSlug() {
        assertThat(Slug.of("Acme-Corp").value()).isEqualTo("acme-corp");
    }

    @Test
    void rejectsBlank() {
        assertThatThrownBy(() -> Slug.of("  ")).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void rejectsTooShort() {
        assertThatThrownBy(() -> Slug.of("ab")).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void rejectsConsecutiveHyphens() {
        assertThatThrownBy(() -> Slug.of("acme--corp")).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void rejectsLeadingOrTrailingHyphen() {
        assertThatThrownBy(() -> Slug.of("-acme")).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Slug.of("acme-")).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void rejectsUnderscoresAndSpaces() {
        assertThatThrownBy(() -> Slug.of("acme_corp")).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Slug.of("acme corp")).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void equalsIsValueBased() {
        assertThat(Slug.of("acme")).isEqualTo(Slug.of("ACME"));
    }

    /** With the default locale, Turkish rules change the letter i, and a valid value is refused. */
    @Test
    void normalizesTheSameWayUnderATurkishDefaultLocale() {
        Locale original = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        try {
            assertThat(Slug.of("INDIGO-TEAM").value()).isEqualTo("indigo-team");
        } finally {
            Locale.setDefault(original);
        }
    }
}
