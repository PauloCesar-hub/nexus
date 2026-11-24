package com.nexus.api.support;

import com.nexus.api.shared.security.CurrentPrincipalHolder;
import com.nexus.api.shared.security.TenantContext;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.slf4j.MDC;

/**
 * Clears request-scoped thread-locals before and after EVERY test (registered
 * globally via META-INF/services + junit-platform.properties).
 *
 * <p>In production {@code JwtAuthenticationFilter} clears them per request.
 * Unit tests that call the real {@code OrganizationAccessService} enter a
 * tenant and nothing cleared it: the next test on the same thread inherited
 * it. CI's test order surfaced that as a failure in
 * {@code AuditRecorderTenantTest} that never happened locally.
 */
public class ThreadContextCleanup implements BeforeEachCallback, AfterEachCallback {

    @Override
    public void beforeEach(ExtensionContext context) {
        clear();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        clear();
    }

    private static void clear() {
        TenantContext.clear();
        CurrentPrincipalHolder.clear();
        MDC.clear();
    }
}
