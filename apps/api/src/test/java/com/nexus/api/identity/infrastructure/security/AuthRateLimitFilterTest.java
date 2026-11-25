package com.nexus.api.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.shared.application.ratelimit.RateLimitDecision;
import com.nexus.api.shared.application.ratelimit.RateLimiter;
import com.nexus.api.shared.application.ratelimit.RateLimiterFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/** ROADMAP 7.3 / ADR-037: which limiter each auth route gets, and what it is keyed on. */
class AuthRateLimitFilterTest {

    private final Map<String, String> created = new HashMap<>();
    private final List<String> keys = new ArrayList<>();
    private boolean refuse;
    private final RateLimiterFactory factory = new RateLimiterFactory() {
        @Override
        public RateLimiter tokenBucket(String name, long capacity, double refillPerSecond) {
            throw new AssertionError("auth routes use sliding windows (ADR-037)");
        }

        @Override
        public RateLimiter slidingWindow(String name, long limit, Duration window) {
            created.put(name, limit + "/" + window);
            return key -> {
                keys.add(name + "|" + key);
                return refuse ? RateLimitDecision.refuse(Duration.ofMillis(1500)) : RateLimitDecision.allow(1);
            };
        }
    };

    private MockHttpServletResponse call(AuthRateLimitFilter filter, String method, String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr("203.0.113.7");
        request.addHeader("X-Forwarded-For", "198.51.100.1");   // forgeable: must be ignored
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    @Test
    void everyRouteGetsASlidingWindowWithItsRule() {
        new AuthRateLimitFilter(JsonMapper.builder().build(), factory, true);
        assertThat(created).containsEntry("auth-login", "30/PT1M")
                .containsEntry("auth-register", "10/PT1H")
                .containsEntry("auth-password-forgot", "5/PT15M")
                .containsEntry("auth-password-reset", "20/PT15M")
                .containsEntry("auth-verify-email", "20/PT15M")
                .containsEntry("auth-refresh", "60/PT1M")
                .hasSize(6);
    }

    @Test
    void keysOnTheRemoteAddressNeverOnForwardedHeaders() throws Exception {
        var filter = new AuthRateLimitFilter(JsonMapper.builder().build(), factory, true);
        call(filter, "POST", "/auth/login");
        assertThat(keys).containsExactly("auth-login|203.0.113.7");
    }

    @Test
    void refusesWith429AndRetryAfterRoundedUp() throws Exception {
        refuse = true;
        var response = call(new AuthRateLimitFilter(JsonMapper.builder().build(), factory, true), "POST", "/auth/login");
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("Retry-After")).isEqualTo("2");
        assertThat(response.getContentAsString()).contains("\"rate_limited\"");
    }

    @Test
    void otherRoutesMethodsAndDisabledAreNotLimited() throws Exception {
        refuse = true;
        var filter = new AuthRateLimitFilter(JsonMapper.builder().build(), factory, true);
        assertThat(call(filter, "POST", "/auth/logout").getStatus()).isEqualTo(200);
        assertThat(call(filter, "GET", "/auth/login").getStatus()).isEqualTo(200);
        assertThat(call(new AuthRateLimitFilter(JsonMapper.builder().build(), factory, false), "POST", "/auth/login")
                .getStatus()).isEqualTo(200);
        assertThat(keys).isEmpty();
    }
}
