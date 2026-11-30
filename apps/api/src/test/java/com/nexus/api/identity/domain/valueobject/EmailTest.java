package com.nexus.api.identity.domain.valueobject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.shared.domain.DomainValidationException;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class EmailTest {

    @Test
    void acceptsWellFormedEmail() {
        Email email = Email.of("Paulo@Example.com");
        assertThat(email.value()).isEqualTo("paulo@example.com"); // normalized to lowercase
    }

    @Test
    void rejectsBlank() {
        assertThatThrownBy(() -> Email.of("  ")).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void rejectsMissingAtSign() {
        assertThatThrownBy(() -> Email.of("not-an-email")).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void rejectsMissingDomain() {
        assertThatThrownBy(() -> Email.of("user@")).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void equalsAndHashCodeAreValueBased() {
        assertThat(Email.of("a@b.com")).isEqualTo(Email.of("A@B.com"));
        assertThat(Email.of("a@b.com")).hasSameHashCodeAs(Email.of("A@B.com"));
    }

    /** With the default locale, Turkish rules change the letter i, and a valid value is refused. */
    @Test
    void normalizesTheSameWayUnderATurkishDefaultLocale() {
        Locale original = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        try {
            assertThat(Email.of("INFO@EXAMPLE.COM").value()).isEqualTo("info@example.com");
        } finally {
            Locale.setDefault(original);
        }
    }
}
