package com.nexus.api.automation.infrastructure.persistence;

import com.nexus.api.automation.domain.model.Automation;
import com.nexus.api.automation.domain.model.AutomationTrigger;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AutomationJpaRepository extends JpaRepository<Automation, UUID> {

    @Query("select a from Automation a where a.projectId = :projectId and a.trigger = :trigger and a.enabled = true "
            + "order by a.createdAt, a.id")
    List<Automation> findEnabled(@Param("projectId") UUID projectId, @Param("trigger") AutomationTrigger trigger);

    @Query("select a from Automation a where a.projectId = :projectId order by a.createdAt desc, a.id desc")
    List<Automation> findByProject(@Param("projectId") UUID projectId);

    long countByProjectId(UUID projectId);
}
