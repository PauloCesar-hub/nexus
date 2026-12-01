package com.nexus.api.project.domain.valueobject;

import com.nexus.api.shared.domain.DomainValidationException;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The address of a project's code repository, always stored as {@code https://host/owner/name}
 * (ADR-074). Also accepts {@code git@host:owner/name.git} and {@code ssh://git@host/owner/name.git}.
 *
 * <p>People paste commands built from it into a TERMINAL, so this is an allowlist, not a URL
 * parser: no character a shell gives a meaning to, no part starting with {@code -} (git and ssh
 * would read it as an option), no credentials, port, query or fragment, ASCII only. Nexus never
 * opens the address.
 */
public final class RepositoryUrl {

    private static final int MAX_LENGTH = 300;
    private static final String LABEL = "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?";
    private static final String HOST = LABEL + "(?:\\." + LABEL + ")+";
    private static final String SEGMENT = "\\.?[A-Za-z0-9_][A-Za-z0-9._-]*";   // ".github" is a real name; "." and ".." never match
    /** Two segments, or more for GitLab subgroups. */
    private static final String PATH = SEGMENT + "(?:/" + SEGMENT + ")+";
    private static final Pattern ACCEPTED = Pattern.compile(
            "(?:https://(?<h1>" + HOST + ")/|ssh://git@(?<h2>" + HOST + ")/|git@(?<h3>" + HOST + "):)(?<path>" + PATH
                    + ")/?");

    private static final Pattern VALID_PATH = Pattern.compile(PATH);

    private final String value;

    private RepositoryUrl(String value) {
        this.value = value;
    }

    public static RepositoryUrl of(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        Matcher m = ACCEPTED.matcher(trimmed);
        // The length first: the pattern never sees a huge input.
        if (trimmed.length() > MAX_LENGTH || !m.matches()) {
            throw invalid();
        }
        String host = m.group("h1") != null ? m.group("h1") : m.group("h2") != null ? m.group("h2") : m.group("h3");
        String path = m.group("path");
        while (path.endsWith(".git")) {   // all of them: reading a stored value back must not change it
            path = path.substring(0, path.length() - ".git".length());
        }
        String value = "https://" + host.toLowerCase(Locale.ROOT) + "/" + path;
        // The SSH forms are shorter than what is stored, and "owner/.git" has no name left.
        if (value.length() > MAX_LENGTH || !VALID_PATH.matcher(path).matches()) {
            throw invalid();
        }
        return new RepositoryUrl(value);
    }

    private static DomainValidationException invalid() {
        return new DomainValidationException("Repository must look like https://github.com/owner/name or "
                + "git@github.com:owner/name.git, with no password, token, port or extra parameters.");
    }

    public String value() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof RepositoryUrl other && value.equals(other.value);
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
