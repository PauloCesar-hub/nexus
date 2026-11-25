package com.nexus.api.incident.infrastructure.persistence;

import com.nexus.api.incident.domain.model.AlertRule;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AlertRuleJpaRepository extends JpaRepository<AlertRule, UUID> {

    @Query("select r from AlertRule r where r.projectId = :projectId and r.metric = :metric and r.enabled = true "
            + "order by r.createdAt, r.id")
    List<AlertRule> findEnabled(@Param("projectId") UUID projectId, @Param("metric") String metric);

    @Query("select r from AlertRule r where r.projectId = :projectId order by r.createdAt desc, r.id desc")
    List<AlertRule> findByProject(@Param("projectId") UUID projectId);

    long countByProjectId(UUID projectId);
}
