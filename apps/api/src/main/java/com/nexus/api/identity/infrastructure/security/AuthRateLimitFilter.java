package com.nexus.api.identity.infrastructure.security;

import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.OptionalLong;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * Per-IP limits on the public auth endpoints (ROADMAP 3.4, ADR-023) -> 429
 * {@code rate_limited} with {@code Retry-After}. Complements the per-ACCOUNT
 * login throttle: this one bounds what one client can do across many
 * accounts (credential stuffing, sign-up spam, reset-mail bombing).
 *
 * <p>The client is {@code request.getRemoteAddr()}. Behind a reverse proxy set
 * {@code server.forward-headers-strategy} so Tomcat rewrites it from TRUSTED
 * proxies only - never parse {@code X-Forwarded-For} here: clients can forge it.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class AuthRateLimitFilter extends OncePerRequestFilter {

    record Rule(int limit, Duration window) {
    }

    /** Exact method + path, like {@code PublicEndpoints}. Logout is not limited: it only ever revokes. */
    static final Map<String, Rule> RULES = Map.of(
            "POST /auth/login", new Rule(30, Duration.ofMinutes(1)),
            "POST /auth/register", new Rule(10, Duration.ofHours(1)),
            "POST /auth/password/forgot", new Rule(5, Duration.ofMinutes(15)),
            "POST /auth/password/reset", new Rule(20, Duration.ofMinutes(15)),
            "POST /auth/verify-email", new Rule(20, Duration.ofMinutes(15)),
            "POST /auth/refresh", new Rule(60, Duration.ofMinutes(1)));

    private final FixedWindowCounter counter = new FixedWindowCounter(100_000);
    private final ObjectMapper objectMapper;
    private final boolean enabled;

    public AuthRateLimitFilter(ObjectMapper objectMapper,
                               @Value("${nexus.security.rate-limit.enabled:true}") boolean enabled) {
        this.objectMapper = objectMapper;
        this.enabled = enabled;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String route = request.getMethod() + " " + request.getRequestURI().substring(request.getContextPath().length());
        Rule rule = enabled ? RULES.get(route) : null;
        if (rule != null) {
            OptionalLong retryAfter = counter.acquire(route + "|" + request.getRemoteAddr(), rule.limit(),
                    rule.window(), Instant.now());
            if (retryAfter.isPresent()) {
                response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
                response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter.getAsLong()));
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                objectMapper.writeValue(response.getWriter(), ProblemResponse.of(HttpStatus.TOO_MANY_REQUESTS,
                        "rate_limited", "Too many requests. Try again later."));
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
