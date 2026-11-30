package com.nexus.api.incident.infrastructure.persistence;

import com.nexus.api.incident.domain.model.Incident;
import com.nexus.api.incident.domain.repository.IncidentOverviewRepository;
import jakarta.persistence.EntityManager;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** Both reads use the partial index idx_incidents_project_unresolved_opened: unresolved incidents are few. */
@Repository
public class IncidentOverviewRepositoryAdapter implements IncidentOverviewRepository {

    private static final String UNRESOLVED = " from Incident i where i.projectId in :projectIds "
            + "and i.status <> com.nexus.api.incident.domain.model.IncidentStatus.RESOLVED";

    private final EntityManager entityManager;

    public IncidentOverviewRepositoryAdapter(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public long countUnresolved(Collection<UUID> projectIds) {
        return projectIds.isEmpty() ? 0 : entityManager.createQuery("select count(i)" + UNRESOLVED, Long.class)
                .setParameter("projectIds", projectIds).getSingleResult();
    }

    @Override
    public List<Incident> newestUnresolved(Collection<UUID> projectIds, int limit) {
        return projectIds.isEmpty() ? List.of() : entityManager
                .createQuery("select i" + UNRESOLVED + " order by i.openedAt desc, i.id desc", Incident.class)
                .setParameter("projectIds", projectIds).setMaxResults(limit).getResultList();
    }
}
