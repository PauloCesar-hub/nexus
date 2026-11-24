package com.nexus.api.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/** ADR-022: one tenant per request, mirrored into the MDC, fully cleared. */
class TenantContextTest {

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void enteringSetsTheTenantAndTheMdc() {
        UUID org = UUID.randomUUID();
        TenantContext.enter(org);
        assertThat(TenantContext.current()).contains(org);
        assertThat(MDC.get(TenantContext.MDC_KEY)).isEqualTo(org.toString());
    }

    @Test
    void reenteringTheSameTenantIsFine() {
        UUID org = UUID.randomUUID();
        TenantContext.enter(org);
        TenantContext.enter(org);
        assertThat(TenantContext.current()).contains(org);
    }

    @Test
    void aSecondDifferentTenantInOneRequestFailsLoudly() {
        UUID first = UUID.randomUUID();
        TenantContext.enter(first);
        assertThatThrownBy(() -> TenantContext.enter(UUID.randomUUID())).isInstanceOf(IllegalStateException.class);
        assertThat(TenantContext.current()).contains(first);   // unchanged
    }

    @Test
    void clearRemovesBothTheTenantAndTheMdc() {
        TenantContext.enter(UUID.randomUUID());
        TenantContext.clear();
        assertThat(TenantContext.current()).isEmpty();
        assertThat(MDC.get(TenantContext.MDC_KEY)).isNull();
    }
}
