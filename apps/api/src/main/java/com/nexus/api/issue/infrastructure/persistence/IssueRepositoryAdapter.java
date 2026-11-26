package com.nexus.api.issue.infrastructure.persistence;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssuePriority;
import com.nexus.api.issue.domain.model.IssueStatus;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.issue.domain.valueobject.IssueListFilter;
import com.nexus.api.shared.domain.pagination.Keyset;
import com.nexus.api.shared.domain.pagination.TimeSort;
import com.nexus.api.shared.infrastructure.persistence.KeysetJpql;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class IssueRepositoryAdapter implements IssueRepository {

    private final IssueJpaRepository jpaRepository;
    private final EntityManager entityManager;

    public IssueRepositoryAdapter(IssueJpaRepository jpaRepository, EntityManager entityManager) {
        this.jpaRepository = jpaRepository;
        this.entityManager = entityManager;
    }

    @Override
    public List<Issue> findPage(IssueListFilter filter, TimeSort sort, Keyset after, int fetchSize) {
        String field = sort.byUpdatedAt() ? "updatedAt" : "createdAt";
        StringBuilder jpql = new StringBuilder(
                "select i from Issue i where i.projectId = :projectId and i.deletedAt is null");   // trash excluded (ADR-017)
        if (!filter.statuses().isEmpty()) {
            jpql.append(" and i.status in :statuses");
        }
        if (!filter.priorities().isEmpty()) {
            jpql.append(" and i.priority in :priorities");
        }
        if (filter.assigneeId() != null) {
            jpql.append(" and i.assigneeId = :assigneeId");
        }
        if (filter.text() != null) {    // V29 / ADR-053: inlined by PostgreSQL into the GIN index expression
            jpql.append(" and function('issue_text_matches', i.title, i.description, :text) = true");
        }
        jpql.append(KeysetJpql.after("i", field, sort.descending(), after))
                .append(KeysetJpql.orderBy("i", field, sort.descending()));

        TypedQuery<Issue> query = entityManager.createQuery(jpql.toString(), Issue.class)
                .setParameter("projectId", filter.projectId());
        if (!filter.statuses().isEmpty()) {
            query.setParameter("statuses", filter.statuses());
        }
        if (!filter.priorities().isEmpty()) {
            query.setParameter("priorities", filter.priorities());
        }
        if (filter.assigneeId() != null) {
            query.setParameter("assigneeId", filter.assigneeId());
        }
        if (filter.text() != null) {
            query.setParameter("text", filter.text());
        }
        return KeysetJpql.bind(query, after, fetchSize).getResultList();
    }

    @Override
    public Optional<Issue> findById(UUID id) {
        return jpaRepository.findById(id);
    }

    @Override
    public Optional<Issue> findByProjectIdAndNumber(UUID projectId, int number) {
        return jpaRepository.findByProjectIdAndNumber(projectId, number);
    }

    @Override
    public Issue save(Issue issue) {
        return jpaRepository.save(issue);
    }

    @Override
    public boolean updateStatusIfVersionMatches(UUID id, IssueStatus newStatus, long expectedVersion) {
        return jpaRepository.updateStatusIfVersionMatches(id, newStatus, expectedVersion, Instant.now()) > 0;
    }

    @Override
    public boolean updateDetailsIfVersionMatches(UUID id, String title, String description, IssuePriority priority,
                                                 long expectedVersion) {
        return jpaRepository.updateDetailsIfVersionMatches(id, title, description, priority, expectedVersion,
                Instant.now()) > 0;
    }

    @Override
    public boolean updateAssigneeIfVersionMatches(UUID id, UUID assigneeId, long expectedVersion) {
        return jpaRepository.updateAssigneeIfVersionMatches(id, assigneeId, expectedVersion, Instant.now()) > 0;
    }

    @Override
    public int unassignUserInProject(UUID projectId, UUID userId) {
        return jpaRepository.unassignUserInProject(projectId, userId, Instant.now());
    }

    @Override
    public List<UUID> projectIdsWithIssuesAssignedTo(UUID userId) {
        return jpaRepository.projectIdsWithIssuesAssignedTo(userId);
    }

    @Override
    public List<UUID> assigneesInProject(UUID projectId) {
        return jpaRepository.assigneesInProject(projectId);
    }

    @Override
    public boolean trashIfVersionMatches(UUID id, UUID by, long expectedVersion) {
        return jpaRepository.trashIfVersionMatches(id, by, expectedVersion, Instant.now()) > 0;
    }

    @Override
    public boolean restoreIfVersionMatches(UUID id, long expectedVersion) {
        return jpaRepository.restoreIfVersionMatches(id, expectedVersion, Instant.now()) > 0;
    }

    @Override
    public List<Issue> findTrashPage(UUID projectId, Keyset after, int fetchSize) {
        // The trash is small by nature: filtered off idx_issues_project_* without a dedicated index (ADR-017).
        String jpql = "select i from Issue i where i.projectId = :projectId and i.deletedAt is not null"
                + KeysetJpql.after("i", "deletedAt", true, after)
                + KeysetJpql.orderBy("i", "deletedAt", true);
        TypedQuery<Issue> query = entityManager.createQuery(jpql, Issue.class).setParameter("projectId", projectId);
        return KeysetJpql.bind(query, after, fetchSize).getResultList();
    }

    @Override
    public List<Issue> findAllByIds(java.util.Collection<UUID> ids) {
        return ids.isEmpty() ? List.of() : jpaRepository.findAllById(ids);
    }

    @Override
    public List<Issue> findActiveAfter(UUID after, int limit) {
        // Primary-key order: a range scan on issues_pkey, no extra index for a background scan.
        String jpql = "select i from Issue i where i.deletedAt is null"
                + (after == null ? "" : " and i.id > :after") + " order by i.id";
        TypedQuery<Issue> query = entityManager.createQuery(jpql, Issue.class).setMaxResults(limit);
        if (after != null) {
            query.setParameter("after", after);
        }
        return query.getResultList();
    }
}
