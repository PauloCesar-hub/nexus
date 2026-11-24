package com.nexus.api.audit.infrastructure.persistence;

import com.nexus.api.audit.domain.model.AuditEvent;
import com.nexus.api.audit.domain.model.AuditFilter;
import com.nexus.api.audit.domain.repository.AuditEventRepository;
import com.nexus.api.shared.domain.pagination.Keyset;
import com.nexus.api.shared.infrastructure.persistence.KeysetJpql;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.util.List;
import org.springframework.stereotype.Repository;

@Repository
public class AuditEventRepositoryAdapter implements AuditEventRepository {

    private final AuditEventJpaRepository jpaRepository;
    private final EntityManager entityManager;

    public AuditEventRepositoryAdapter(AuditEventJpaRepository jpaRepository, EntityManager entityManager) {
        this.jpaRepository = jpaRepository;
        this.entityManager = entityManager;
    }

    /** Flushed now: a failing audit write must fail the business transaction it belongs to (ADR-024). */
    @Override
    public void append(AuditEvent event) {
        jpaRepository.saveAndFlush(event);
    }

    @Override
    public List<AuditEvent> findPage(AuditFilter filter, Keyset after, int fetchSize) {
        String jpql = "select e from AuditEvent e where e.tenantId = :tenantId"
                + (filter.type() != null ? " and e.type = :type" : "")
                + (filter.actorId() != null ? " and e.actorId = :actorId" : "")
                + (filter.resourceId() != null ? " and e.resourceId = :resourceId" : "")
                + KeysetJpql.after("e", "occurredAt", true, after)
                + KeysetJpql.orderBy("e", "occurredAt", true);
        TypedQuery<AuditEvent> query = entityManager.createQuery(jpql, AuditEvent.class)
                .setParameter("tenantId", filter.tenantId());
        if (filter.type() != null) {
            query.setParameter("type", filter.type());
        }
        if (filter.actorId() != null) {
            query.setParameter("actorId", filter.actorId());
        }
        if (filter.resourceId() != null) {
            query.setParameter("resourceId", filter.resourceId());
        }
        return KeysetJpql.bind(query, after, fetchSize).getResultList();
    }
}
