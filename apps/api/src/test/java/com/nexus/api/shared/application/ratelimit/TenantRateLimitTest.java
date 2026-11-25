package com.nexus.api.shared.application.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class TenantRateLimitTest {

    private final List<String> charged = new ArrayList<>();
    private boolean refuse;
    private final RateLimiterFactory factory = new RateLimiterFactory() {
        @Override
        public RateLimiter tokenBucket(String name, long capacity, double refillPerSecond) {
            return key -> {
                charged.add(name + ":" + key);
                return refuse ? RateLimitDecision.refuse(Duration.ofMillis(2500)) : RateLimitDecision.allow(1);
            };
        }

        @Override
        public RateLimiter slidingWindow(String name, long limit, Duration window) {
            throw new UnsupportedOperationException();
        }
    };
    private final UUID org = UUID.randomUUID();

    private static void inAnHttpRequest() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
    }

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void chargesTheTenantOncePerRequest() {
        var limit = new TenantRateLimit(factory, true, 10, 1);
        inAnHttpRequest();
        limit.charge(org);
        limit.charge(org);                       // e.g. getForMember, then isMember for an assignee
        assertThat(charged).containsExactly("tenant:" + org);

        inAnHttpRequest();                       // the next request is charged again
        limit.charge(org);
        assertThat(charged).hasSize(2);
    }

    @Test
    void workWithoutAnHttpRequestIsNeverCharged() {
        new TenantRateLimit(factory, true, 10, 1).charge(org);   // outbox consumer, broker thread...
        assertThat(charged).isEmpty();
    }

    @Test
    void aRefusalCarriesTheRetryAfter() {
        refuse = true;
        var limit = new TenantRateLimit(factory, true, 10, 1);
        inAnHttpRequest();
        assertThatThrownBy(() -> limit.charge(org))
                .isInstanceOfSatisfying(RateLimitExceededException.class,
                        ex -> assertThat(ex.retryAfter()).isEqualTo(Duration.ofMillis(2500)));
    }

    @Test
    void disabledChargesNothing() {
        var limit = new TenantRateLimit(factory, false, 10, 1);
        inAnHttpRequest();
        limit.charge(org);
        assertThat(charged).isEmpty();
    }
}
