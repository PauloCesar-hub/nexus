package com.nexus.api.shared.security;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * The ONLY requests that may proceed without an authenticated principal
 * (ADR-005). Everything else gets a {@code 401} from
 * {@link JwtAuthenticationFilter} before reaching any controller.
 *
 * <p>Matching is exact on method + canonical path: no prefixes, no wildcards
 * beyond the health-group rule. Adding an entry here makes an endpoint public
 * to the internet - it must come with a test in
 * {@code DenyByDefaultIntegrationTest}, which pins this list.
 *
 * <p>Deliberately NOT public yet: {@code /auth/refresh} and
 * {@code /auth/logout} (501 stubs - open them when they are implemented, not
 * before), and every actuator endpoint other than health.
 */
final class PublicEndpoints {

    private static final Set<String> EXACT = Set.of(
            "POST /auth/register",
            "POST /auth/login",
            "POST /auth/verify-email",
            "POST /auth/password/forgot",
            "POST /auth/password/reset",
            "GET /actuator/health");

    /** Health groups for orchestrator probes, e.g. /actuator/health/liveness. */
    private static final Pattern HEALTH_GROUP = Pattern.compile("^/actuator/health/[a-z]+$");

    private PublicEndpoints() {
    }

    static boolean isPublic(String method, String canonicalPath) {
        if (EXACT.contains(method + " " + canonicalPath)) {
            return true;
        }
        return "GET".equals(method) && HEALTH_GROUP.matcher(canonicalPath).matches();
    }
}
