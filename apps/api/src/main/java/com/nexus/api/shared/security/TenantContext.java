package com.nexus.api.shared.security;

import java.util.Optional;
import java.util.UUID;
import org.slf4j.MDC;

/**
 * The tenant (organization) the current request operates in (ROADMAP 3.3,
 * ADR-022). NOT taken from the client - no header, no token claim: it is the
 * organization of the resource the path addresses, recorded by
 * {@code OrganizationAccessService} at the moment it GRANTS access. A denied
 * request (404/403 before access) therefore has no tenant.
 *
 * <p>Invariant: at most ONE tenant per request. Touching a second
 * organization is a bug (a cross-tenant code path) and fails loudly.
 *
 * <p>Mirrored into the logging MDC as {@code tenant_id}. Cleared by
 * {@link JwtAuthenticationFilter} at the end of every request - Tomcat reuses
 * threads, and a leaked tenant would mislabel the next request's logs and,
 * later, its audit records.
 */
public final class TenantContext {

    public static final String MDC_KEY = RequestContextTags.TENANT_MDC;

    private static final ThreadLocal<UUID> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    /**
     * @throws IllegalStateException if this request already operates in a DIFFERENT tenant
     */
    public static void enter(UUID organizationId) {
        if (organizationId == null) {
            throw new IllegalArgumentException("organizationId is required");
        }
        UUID current = CURRENT.get();
        if (current == null) {
            CURRENT.set(organizationId);
            RequestContextTags.tenant(organizationId);   // MDC + span attribute (9.1)
        } else if (!current.equals(organizationId)) {
            throw new IllegalStateException("request already operates in tenant " + current
                    + "; refusing to also enter " + organizationId + " (ADR-022)");
        }
    }

    public static Optional<UUID> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    public static void clear() {
        CURRENT.remove();
        MDC.remove(MDC_KEY);
    }
}
