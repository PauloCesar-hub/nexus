package com.nexus.api.shared.security;

import com.nexus.api.shared.application.ratelimit.RateLimitDecision;
import com.nexus.api.shared.application.ratelimit.RateLimiter;
import com.nexus.api.shared.application.ratelimit.RateLimiterFactory;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * Per-user budget on every authenticated request (ROADMAP 7.2, ADR-036): a
 * token bucket - UI bursts (opening a board fires a dozen requests) pass,
 * a sustained flood does not. Keyed by the principal's id, never by anything
 * the client chooses.
 *
 * <p>Runs after {@link JwtAuthenticationFilter} (+10, it needs the principal)
 * and before {@code IdempotencyKeyFilter} (+20): a refused request never opens
 * a transaction or reserves an idempotency key. Anonymous requests (only the
 * public auth endpoints get this far) are limited per IP by the auth filter.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 15)
public class ApiRateLimitFilter extends OncePerRequestFilter {

    private final RateLimiter limiter;
    private final ObjectMapper json;

    public ApiRateLimitFilter(RateLimiterFactory factory, ObjectMapper json,
                              @Value("${nexus.rate-limit.user.enabled:true}") boolean enabled,
                              @Value("${nexus.rate-limit.user.capacity:200}") long capacity,
                              @Value("${nexus.rate-limit.user.refill-per-second:50}") double refillPerSecond) {
        this.limiter = enabled ? factory.tokenBucket("user", capacity, refillPerSecond) : null;
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<AuthenticatedPrincipal> principal = CurrentPrincipalHolder.get();
        if (limiter != null && principal.isPresent()) {
            RateLimitDecision decision = limiter.tryAcquire(principal.get().userId().toString());
            if (!decision.allowed()) {
                TooManyRequests.write(response, decision.retryAfter(), json);
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
