package com.nexus.api.identity.infrastructure.security;

import com.nexus.api.shared.application.ratelimit.RateLimitDecision;
import com.nexus.api.shared.application.ratelimit.RateLimiter;
import com.nexus.api.shared.application.ratelimit.RateLimiterFactory;
import com.nexus.api.shared.security.TooManyRequests;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * Per-IP limits on the public auth endpoints (ROADMAP 3.4/7.3, ADR-023/037)
 * -> 429 {@code rate_limited} with {@code Retry-After}. Complements the
 * per-ACCOUNT login throttle: this one bounds what one client can do across
 * many accounts (credential stuffing, sign-up spam, reset-mail bombing).
 *
 * <p>Sliding window (ADR-035): a fixed window let a client spend the limit at
 * the end of one window and again at the start of the next - 2x in a second,
 * exactly the burst a brute-forcer wants. On the configured store (ADR-036):
 * with several instances the limit holds across all of them.
 *
 * <p>The client is {@code request.getRemoteAddr()}. Behind a reverse proxy (the web BFF)
 * Tomcat rewrites it from {@code X-Forwarded-For} for peers in {@code NEXUS_TRUSTED_PROXIES}
 * only (ADR-056) - never parse the header here: clients can forge it.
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

    private final Map<String, RateLimiter> limiters = new HashMap<>();
    private final ObjectMapper objectMapper;
    private final boolean enabled;

    public AuthRateLimitFilter(ObjectMapper objectMapper, RateLimiterFactory factory,
                               @Value("${nexus.security.rate-limit.enabled:true}") boolean enabled) {
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        RULES.forEach((route, rule) -> limiters.put(route,
                factory.slidingWindow(limiterName(route), rule.limit(), rule.window())));
    }

    /** {@code POST /auth/password/forgot} -> {@code auth-password-forgot}: Redis key prefix and metric tag. */
    static String limiterName(String route) {
        return route.substring(route.indexOf(' ') + 2).replace('/', '-');
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String route = request.getMethod() + " " + request.getRequestURI().substring(request.getContextPath().length());
        RateLimiter limiter = enabled ? limiters.get(route) : null;
        if (limiter != null) {
            RateLimitDecision decision = limiter.tryAcquire(request.getRemoteAddr());
            if (!decision.allowed()) {
                TooManyRequests.write(response, decision.retryAfter(), objectMapper);
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
