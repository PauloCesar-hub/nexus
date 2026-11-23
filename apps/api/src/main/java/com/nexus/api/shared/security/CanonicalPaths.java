package com.nexus.api.shared.security;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Decides whether a raw request path is in canonical form - the precondition
 * for {@link PublicEndpoints} to be trusted (ADR-005).
 *
 * <p>Why this exists: the allowlist matches on the path string, while Tomcat
 * and Spring MVC each normalise paths in their own way (dot segments, path
 * parameters after {@code ;}, duplicate slashes, percent-encoding). Any
 * difference between "the path the filter checked" and "the path MVC routed"
 * is an authentication bypass. Instead of trying to normalise exactly like
 * both of them, we refuse anything that would need normalising at all - the
 * same approach as Spring Security's {@code StrictHttpFirewall}.
 *
 * <p>Nexus paths are plain ASCII (fixed words, UUIDs, lowercase slugs), so
 * nothing legitimate is rejected. If a future endpoint needs percent-encoded
 * path segments, revisit this class deliberately, with tests.
 */
final class CanonicalPaths {

    /** Visible ASCII only, no backslash, no semicolon (path parameters). */
    private static final Pattern ALLOWED_CHARS = Pattern.compile("^/[\\x21-\\x7E&&[^\\\\;]]*$");

    /** Encoded '.', '/', '\', ';', '%' and NUL: only useful for smuggling. */
    private static final Pattern DANGEROUS_ENCODINGS = Pattern.compile("%(2e|2f|5c|3b|25|00)");

    private CanonicalPaths() {
    }

    static boolean isCanonical(String rawPath) {
        if (rawPath == null || !ALLOWED_CHARS.matcher(rawPath).matches()) {
            return false;
        }
        if (rawPath.contains("//")) {
            return false;
        }
        if (DANGEROUS_ENCODINGS.matcher(rawPath.toLowerCase(Locale.ROOT)).find()) {
            return false;
        }
        for (String segment : rawPath.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) {
                return false;
            }
        }
        return true;
    }
}
