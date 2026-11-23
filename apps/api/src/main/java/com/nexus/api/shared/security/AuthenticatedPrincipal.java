package com.nexus.api.shared.security;

import java.util.UUID;

/**
 * The authenticated caller, as established by {@code JwtAuthenticationFilter}
 * and made available to any bounded context via {@code CurrentPrincipalHolder}.
 *
 * <p>This is intentionally the full extent of "who is calling" for now -
 * it does not carry organization/tenant membership or roles. Per the
 * pipeline in project brief section 10
 * (Authentication → Identity → Tenant → Authorization → Resource), tenant
 * resolution is the next stage, and belongs to the Organization bounded
 * context once it exists - not bolted onto this record prematurely.
 */
public record AuthenticatedPrincipal(UUID userId, String email, String displayName) {
}
