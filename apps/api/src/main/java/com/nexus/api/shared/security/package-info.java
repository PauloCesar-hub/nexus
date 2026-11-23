/**
 * Cross-cutting authentication primitives shared by every bounded context:
 * the deny-by-default JWT filter and its allowlist ({@code PublicEndpoints},
 * ADR-005), the request-scoped principal holder, and the exception thrown
 * when a protected resource is hit without one.
 *
 * <p>Deliberately NOT full Spring Security - see
 * {@code CurrentPrincipalHolder}'s Javadoc for why, and revisit if/when
 * OAuth2/OIDC/PKCE (project brief, section 9) makes the tradeoff no longer
 * worth it.
 */
package com.nexus.api.shared.security;
