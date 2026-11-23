package com.nexus.api.organization.domain.valueobject;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * URL-safe, human-chosen organization identifier (e.g. {@code acme-corp}).
 * Distinct from the surrogate UUID primary key - this is what would appear
 * in a URL or subdomain if Nexus ever exposes one.
 */
public final class Slug {

    private static final Pattern PATTERN = Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*$");
    private static final int MIN_LENGTH = 3;
    private static final int MAX_LENGTH = 63;

    private final String value;

    private Slug(String value) {
        this.value = value;
    }

    public static Slug of(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Slug must not be blank");
        }
        String normalized = raw.trim().toLowerCase();
        if (normalized.length() < MIN_LENGTH || normalized.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "Slug must be between " + MIN_LENGTH + " and " + MAX_LENGTH + " characters: " + raw);
        }
        if (!PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException(
                    "Slug must be lowercase alphanumeric with single hyphens between segments (e.g. 'acme-corp'): "
                            + raw);
        }
        return new Slug(normalized);
    }

    public String value() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        return o instanceof Slug other && value.equals(other.value);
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
