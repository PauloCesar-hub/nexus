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
 * <p>{@code /auth/refresh} and {@code /auth/logout} are public because the
 * refresh token in the body is the credential (ADR-020). Deliberately NOT
 * public: every actuator endpoint other than health.
 */
public final class PublicEndpoints {

    private static final Set<String> EXACT = Set.of(
            "POST /auth/register",
            "POST /auth/login",
            "POST /auth/verify-email",
            "POST /auth/password/forgot",
            "POST /auth/password/reset",
            "POST /auth/refresh",
            "POST /auth/logout",
            // WebSocket handshake (ADR-031): authentication happens in the STOMP CONNECT frame.
            "GET /ws",
            // Alertmanager -> incidents (ADR-047): authenticated in the controller by its own token scheme,
            // 404 when no token is configured. Not a user, so no JWT.
            "POST /integrations/alertmanager",
            "GET /actuator/health");

    /** Health groups for orchestrator probes, e.g. /actuator/health/liveness. */
    private static final Pattern HEALTH_GROUP = Pattern.compile("^/actuator/health/[a-z]+$");

    private PublicEndpoints() {
    }

    public static boolean isPublic(String method, String canonicalPath) {
        if (EXACT.contains(method + " " + canonicalPath)) {
            return true;
        }
        return "GET".equals(method) && HEALTH_GROUP.matcher(canonicalPath).matches();
    }
}
