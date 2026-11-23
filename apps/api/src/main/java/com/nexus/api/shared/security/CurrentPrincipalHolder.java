package com.nexus.api.shared.security;

import java.util.Optional;

/**
 * Request-scoped holder for the {@code AuthenticatedPrincipal}, populated by
 * {@code JwtAuthenticationFilter} and read by any controller/service that
 * needs to know who's calling.
 *
 * <p>Backed by a {@code ThreadLocal} rather than Spring's
 * {@code SecurityContextHolder} because there is no Spring Security
 * dependency in this project yet (deliberately deferred - see project
 * brief section 9). This is safe under Spring MVC's default thread-per-request
 * servlet model. It would NOT be safe as-is under a reactive/WebFlux stack
 * or if request handling ever hops threads (e.g. via {@code @Async}) -
 * whoever introduces either of those needs to revisit this class first.
 *
 * <p>{@code JwtAuthenticationFilter} is responsible for always calling
 * {@link #clear()} in a {@code finally} block so a pooled servlet-container
 * thread never leaks one request's principal into the next.
 */
public final class CurrentPrincipalHolder {

    private static final ThreadLocal<AuthenticatedPrincipal> CURRENT = new ThreadLocal<>();

    private CurrentPrincipalHolder() {
    }

    public static void set(AuthenticatedPrincipal principal) {
        CURRENT.set(principal);
    }

    public static Optional<AuthenticatedPrincipal> get() {
        return Optional.ofNullable(CURRENT.get());
    }

    /**
     * @throws UnauthenticatedException if no principal was established for this request
     */
    public static AuthenticatedPrincipal require() {
        return get().orElseThrow(UnauthenticatedException::new);
    }

    public static void clear() {
        CURRENT.remove();
    }
}
