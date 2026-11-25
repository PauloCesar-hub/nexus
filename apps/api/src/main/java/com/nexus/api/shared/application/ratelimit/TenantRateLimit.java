package com.nexus.api.shared.application.ratelimit;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Per-tenant budget (ROADMAP 7.2, ADR-036): one noisy organization must not
 * starve the others. Charged when {@code OrganizationAccessService} GRANTS
 * access - never from the organization id in the path: anyone could then
 * spend a victim tenant's budget with requests that only ever get 404.
 *
 * <p>Once per HTTP request (a request attribute), and only on HTTP requests:
 * outbox consumers, realtime broker threads and mail have no request and are
 * not charged.
 */
@Component
public class TenantRateLimit {

    static final String CHARGED = TenantRateLimit.class.getName() + ".charged";

    private final RateLimiter limiter;

    public TenantRateLimit(RateLimiterFactory factory,
                           @Value("${nexus.rate-limit.tenant.enabled:true}") boolean enabled,
                           @Value("${nexus.rate-limit.tenant.capacity:2000}") long capacity,
                           @Value("${nexus.rate-limit.tenant.refill-per-second:500}") double refillPerSecond) {
        this.limiter = enabled ? factory.tokenBucket("tenant", capacity, refillPerSecond) : null;
    }

    /** @throws RateLimitExceededException when this tenant is over its budget */
    public void charge(UUID organizationId) {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (limiter == null || request == null
                || request.getAttribute(CHARGED, RequestAttributes.SCOPE_REQUEST) != null) {
            return;
        }
        request.setAttribute(CHARGED, organizationId, RequestAttributes.SCOPE_REQUEST);
        RateLimitDecision decision = limiter.tryAcquire(organizationId.toString());
        if (!decision.allowed()) {
            throw new RateLimitExceededException(decision.retryAfter());
        }
    }
}
