package com.nexus.api.incident.infrastructure.persistence;

import com.nexus.api.incident.domain.model.AlertRule;
import com.nexus.api.incident.domain.repository.AlertRuleRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class AlertRuleRepositoryAdapter implements AlertRuleRepository {

    private final AlertRuleJpaRepository jpa;
    private final EntityManager entityManager;

    public AlertRuleRepositoryAdapter(AlertRuleJpaRepository jpa, EntityManager entityManager) {
        this.jpa = jpa;
        this.entityManager = entityManager;
    }

    @Override
    public AlertRule save(AlertRule rule) {
        return jpa.saveAndFlush(rule);
    }

    @Override
    public Optional<AlertRule> findById(UUID id) {
        return jpa.findById(id);
    }

    @Override
    public List<AlertRule> findEnabled(UUID projectId, String metric) {
        return jpa.findEnabled(projectId, metric);
    }

    @Override
    public List<AlertRule> findByProject(UUID projectId) {
        return jpa.findByProject(projectId);
    }

    @Override
    public long countByProject(UUID projectId) {
        return jpa.countByProjectId(projectId);
    }

    /** PESSIMISTIC_WRITE = SELECT ... FOR UPDATE, and a refresh: the row as it is NOW, not as first read. */
    @Override
    public Optional<AlertRule> lock(UUID id) {
        AlertRule rule = entityManager.find(AlertRule.class, id);
        if (rule == null) {
            return Optional.empty();
        }
        entityManager.refresh(rule, LockModeType.PESSIMISTIC_WRITE);
        return Optional.of(rule);
    }
}
