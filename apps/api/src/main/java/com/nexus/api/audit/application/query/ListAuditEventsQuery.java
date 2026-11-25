package com.nexus.api.audit.application.query;

import com.nexus.api.audit.domain.model.AuditEvent;
import com.nexus.api.audit.domain.model.AuditEventType;
import com.nexus.api.audit.domain.model.AuditFilter;
import com.nexus.api.audit.domain.repository.AuditEventRepository;
import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.organization.application.service.OrganizationPermission;
import com.nexus.api.shared.application.pagination.Pagination;
import com.nexus.api.shared.application.pagination.Slice;
import com.nexus.api.shared.domain.DomainValidationException;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code GET /organizations/{id}/audit-events} (ROADMAP 4.3): one tenant's
 * trail, newest first, keyset-paginated, filterable by type / actor /
 * resource. Non-members get the organization 404; members without
 * {@code audit.read} a 403 (ADR-013).
 */
@Service
public class ListAuditEventsQuery {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final OrganizationAccessService organizationAccess;
    private final AuditEventRepository repository;

    public ListAuditEventsQuery(OrganizationAccessService organizationAccess, AuditEventRepository repository) {
        this.organizationAccess = organizationAccess;
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Slice<AuditEntry> list(UUID organizationId, UUID callerId, String rawType, UUID actorId, UUID resourceId,
                                  Integer requestedLimit, String cursor) {
        organizationAccess.requirePermission(organizationId, callerId, OrganizationPermission.AUDIT_READ);
        AuditEventType type = parseType(rawType);
        int limit = Pagination.limit(requestedLimit);
        String fingerprint = Pagination.fingerprint("audit", organizationId, type, actorId, resourceId);
        Keyset after = Pagination.decode(cursor, fingerprint);
        List<AuditEvent> page = repository.findPage(new AuditFilter(organizationId, type, actorId, resourceId), after,
                limit + 1);
        Slice<AuditEvent> slice = Pagination.slice(page, limit, e -> new Keyset(e.occurredAt(), e.id()), fingerprint);
        return new Slice<>(slice.items().stream().map(ListAuditEventsQuery::toEntry).toList(), slice.nextCursor());
    }

    /**
     * The newest audit records of an organization for a read-only consumer acting for a
     * caller (the assistant, ADR-050): {@code empty()} without {@code audit.read}, a
     * boolean check - nothing thrown to catch across a transactional bean.
     */
    @Transactional(readOnly = true)
    public Optional<List<AuditEntry>> recentFor(UUID organizationId, UUID callerId, int limit) {
        if (!organizationAccess.hasPermission(organizationId, callerId, OrganizationPermission.AUDIT_READ)) {
            return Optional.empty();
        }
        return Optional.of(repository.findPage(new AuditFilter(organizationId, null, null, null), null,
                Math.clamp(limit, 1, 20)).stream().map(ListAuditEventsQuery::toEntry).toList());
    }

    private static AuditEntry toEntry(AuditEvent e) {
        return new AuditEntry(e.id(), e.type().name(), e.actorId(), e.resourceId(), JSON.readValue(e.metadata(), MAP),
                e.occurredAt());
    }

    private static AuditEventType parseType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return AuditEventType.valueOf(raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new DomainValidationException("Unknown audit event type.");
        }
    }
}
