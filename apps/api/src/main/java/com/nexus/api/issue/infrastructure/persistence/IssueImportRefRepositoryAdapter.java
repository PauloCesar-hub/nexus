package com.nexus.api.issue.infrastructure.persistence;

import com.nexus.api.issue.domain.model.ImportSource;
import com.nexus.api.issue.domain.repository.IssueImportRefRepository;
import jakarta.persistence.EntityManager;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** Native SQL through the EntityManager, so pending issue inserts are flushed before the foreign key is checked. */
@Repository
public class IssueImportRefRepositoryAdapter implements IssueImportRefRepository {

    private final EntityManager entityManager;

    public IssueImportRefRepositoryAdapter(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Set<String> findImported(UUID projectId, ImportSource source, Collection<String> externalIds) {
        if (externalIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(entityManager.createNativeQuery("SELECT external_id FROM issue_import_refs "
                        + "WHERE project_id = :projectId AND source = :source AND external_id IN (:ids)", String.class)
                .setParameter("projectId", projectId)
                .setParameter("source", source.name())
                .setParameter("ids", externalIds)
                .getResultList());
    }

    @Override
    public void add(UUID projectId, ImportSource source, String externalId, UUID issueId) {
        entityManager.createNativeQuery("INSERT INTO issue_import_refs (project_id, source, external_id, issue_id) "
                        + "VALUES (:projectId, :source, :externalId, :issueId)")
                .setParameter("projectId", projectId)
                .setParameter("source", source.name())
                .setParameter("externalId", externalId)
                .setParameter("issueId", issueId)
                .executeUpdate();
    }
}
