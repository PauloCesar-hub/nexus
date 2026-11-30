package com.nexus.api.identity.domain.valueobject;

import com.nexus.api.shared.domain.DomainValidationException;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Email value object. Encodes the "this is a syntactically valid email"
 * invariant so it can't be represented by an invalid {@code String} once
 * constructed - deliberately not attempting full RFC 5322 compliance,
 * just enough to catch obviously malformed input at the domain boundary.
 *
 * <p>No JPA/Jackson annotations here on purpose (see
 * {@code identity.infrastructure.persistence.EmailAttributeConverter} for
 * the JPA mapping adapter) - this class should be usable in a plain unit
 * test with zero framework on the classpath.
 */
public final class Email {

    private static final Pattern PATTERN =
            Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    private final String value;

    private Email(String value) {
        this.value = value;
    }

    public static Email of(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new DomainValidationException("Email must not be blank.");
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (!PATTERN.matcher(normalized).matches()) {
            throw new DomainValidationException("Email is not well-formed.");
        }
        return new Email(normalized);
    }

    public String value() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        return o instanceof Email other && value.equals(other.value);
    }

    @Override
    public int hashCode() {
        return Objects.hash(value);
    }

    @Override
    public String toString() {
        return value;
    }
}
