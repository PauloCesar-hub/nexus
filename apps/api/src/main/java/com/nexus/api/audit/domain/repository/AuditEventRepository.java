package com.nexus.api.audit.domain.repository;

import com.nexus.api.audit.domain.model.AuditEvent;
import com.nexus.api.audit.domain.model.AuditFilter;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.List;

/** Append and read - there is deliberately no update or delete (ADR-024). */
public interface AuditEventRepository {

    void append(AuditEvent event);

    /** Newest first, keyset on (occurred_at, id) - idx_audit_events_tenant_occurred (V16). */
    List<AuditEvent> findPage(AuditFilter filter, Keyset after, int fetchSize);
}
