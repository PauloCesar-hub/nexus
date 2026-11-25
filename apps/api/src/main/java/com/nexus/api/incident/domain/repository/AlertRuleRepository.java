package com.nexus.api.incident.domain.repository;

import com.nexus.api.incident.domain.model.AlertRule;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AlertRuleRepository {

    AlertRule save(AlertRule rule);

    Optional<AlertRule> findById(UUID id);

    /** Enabled rules of the project for this metric (idx_alert_rules_project_metric). */
    List<AlertRule> findEnabled(UUID projectId, String metric);

    /** All rules of the project, newest first. Bounded: {@code AlertRuleService.MAX_PER_PROJECT}. */
    List<AlertRule> findByProject(UUID projectId);

    long countByProject(UUID projectId);

    /**
     * SELECT ... FOR UPDATE, re-read: evaluations of the same rule serialize here, so
     * "is there an unresolved incident? if not, open one" cannot race (ADR-013).
     */
    Optional<AlertRule> lock(UUID id);
}
