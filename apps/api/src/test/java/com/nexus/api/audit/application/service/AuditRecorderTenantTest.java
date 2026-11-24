package com.nexus.api.audit.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.audit.domain.model.AuditEventType;
import com.nexus.api.shared.security.TenantContext;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** ADR-024: which tenant a record belongs to - and the two cases that must never be recorded silently. */
class AuditRecorderTenantTest {

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void theEventsOwnOrganizationWins() {
        UUID org = UUID.randomUUID();
        assertThat(AuditRecorder.tenant(org, AuditEventType.ORGANIZATION_CREATED)).isEqualTo(org);
        TenantContext.enter(org);
        assertThat(AuditRecorder.tenant(org, AuditEventType.PROJECT_CREATED)).isEqualTo(org);
    }

    @Test
    void otherwiseTheRequestsTenant() {
        UUID org = UUID.randomUUID();
        TenantContext.enter(org);
        assertThat(AuditRecorder.tenant(null, AuditEventType.ISSUE_CREATED)).isEqualTo(org);
    }

    @Test
    void aRecordForAnotherTenantThanTheRequestsIsRefused() {
        TenantContext.enter(UUID.randomUUID());
        assertThatThrownBy(() -> AuditRecorder.tenant(UUID.randomUUID(), AuditEventType.MEMBER_ADDED))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aTenantScopedRecordWithNoTenantIsRefused() {
        assertThatThrownBy(() -> AuditRecorder.tenant(null, AuditEventType.ISSUE_CREATED))
                .isInstanceOf(IllegalStateException.class);
    }
}
