package com.nexus.api.project.domain.valueobject;

import com.nexus.api.shared.domain.DomainValidationException;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Short, uppercase project identifier unique within its organization
 * (e.g. {@code NEXUS}, {@code API1}) - the {@code key} column backing
 * {@code uq_projects_org_key}. Distinct from the surrogate UUID primary
 * key, same relationship {@code Slug} has to {@code Organization.id}.
 */
public final class ProjectKey {

    private static final Pattern PATTERN = Pattern.compile("^[A-Z][A-Z0-9]{1,9}$");

    private final String value;

    private ProjectKey(String value) {
        this.value = value;
    }

    public static ProjectKey of(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new DomainValidationException("Project key must not be blank.");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!PATTERN.matcher(normalized).matches()) {
            throw new DomainValidationException(
                    "Project key must be 2-10 uppercase letters/digits, starting with a letter (e.g. 'NEXUS').");
        }
        return new ProjectKey(normalized);
    }

    public String value() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        return o instanceof ProjectKey other && value.equals(other.value);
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
