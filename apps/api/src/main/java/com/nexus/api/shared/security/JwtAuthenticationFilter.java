package com.nexus.api.shared.security;

import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * Deny-by-default authentication gate (ADR-005). For every request, in order:
 *
 * <ol>
 *   <li><b>Non-canonical path</b> ({@code ..}, {@code ;}, {@code //}, encoded
 *       separators) -> {@code 400 malformed_request}. The allowlist below
 *       matches path strings, so a path Tomcat/MVC would normalise
 *       differently could otherwise bypass it. See {@link CanonicalPaths}.</li>
 *   <li><b>Bearer token present but invalid/expired</b> -> {@code 401
 *       invalid_token}, even on public endpoints (fail closed).</li>
 *   <li><b>No principal and not in {@link PublicEndpoints}</b> -> {@code 401
 *       unauthenticated}, same body as {@code CurrentPrincipalHolder.require()}
 *       produces. This includes unknown paths, so anonymous callers cannot map
 *       which routes exist.</li>
 *   <li>Otherwise continue; the principal (if any) is in
 *       {@code CurrentPrincipalHolder} and is always cleared afterwards, so a
 *       pooled thread never carries it into the next request.</li>
 * </ol>
 *
 * <p>Controllers still call {@code CurrentPrincipalHolder.require()} first:
 * that is now defence in depth (and how they obtain the principal), no longer
 * the only line of defence.
 *
 * <p>Rejections are written here directly: Spring MVC's exception advice only
 * runs after {@code DispatcherServlet}, downstream of this filter.
 *
 * <p>Not yet doing: tenant resolution - next stage of the pipeline
 * (Authentication -> Identity -> Tenant -> Authorization -> Resource), owned
 * by the Organization context.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)   // before IdempotencyKeyFilter (+20), which needs the principal
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";
    /** The caller's id in every log line (ADR-022); the tenant is added by {@link TenantContext}. */
    static final String USER_MDC_KEY = RequestContextTags.USER_MDC;

    private final TokenValidator tokenValidator;
    private final ObjectMapper objectMapper;

    public JwtAuthenticationFilter(TokenValidator tokenValidator, ObjectMapper objectMapper) {
        this.tokenValidator = tokenValidator;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        // Everything inside try/finally: request-scoped state (principal, tenant, MDC)
        // must never survive into the next request served by this pooled thread.
        try {
            String path = request.getRequestURI().substring(request.getContextPath().length());
            if (!CanonicalPaths.isCanonical(path)) {
                write(response, HttpStatus.BAD_REQUEST, "malformed_request", "Request path is not in canonical form.");
                return;
            }

            String header = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (header != null && header.startsWith(BEARER_PREFIX)) {
                String rawToken = header.substring(BEARER_PREFIX.length()).trim();
                try {
                    AuthenticatedPrincipal principal = tokenValidator.validate(rawToken);
                    CurrentPrincipalHolder.set(principal);
                    RequestContextTags.user(principal.userId());   // MDC + server span attribute (9.1)
                } catch (InvalidTokenException invalid) {
                    write(response, HttpStatus.UNAUTHORIZED, "invalid_token",
                            "The provided access token is invalid or expired.");
                    return;
                } catch (DataAccessResourceFailureException | CannotCreateTransactionException unavailable) {
                    write(response, HttpStatus.SERVICE_UNAVAILABLE, "database_unavailable",
                            "Service temporarily unavailable.");
                    return;
                }
            }

            if (CurrentPrincipalHolder.get().isEmpty() && !PublicEndpoints.isPublic(request.getMethod(), path)) {
                write(response, HttpStatus.UNAUTHORIZED, "unauthenticated", "Authentication required.");
                return;
            }
            filterChain.doFilter(request, response);
        } finally {
            CurrentPrincipalHolder.clear();
            TenantContext.clear();
            MDC.remove(USER_MDC_KEY);
        }
    }

    private void write(HttpServletResponse response, HttpStatus status, String error, String message)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), ProblemResponse.of(status, error, message));
    }
}
