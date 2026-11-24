package com.nexus.api.issue.infrastructure.persistence;

import com.nexus.api.issue.domain.model.IssueComment;
import com.nexus.api.issue.domain.repository.CommentRepository;
import com.nexus.api.shared.domain.pagination.Keyset;
import com.nexus.api.shared.infrastructure.persistence.KeysetJpql;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class CommentRepositoryAdapter implements CommentRepository {

    private final CommentJpaRepository jpaRepository;
    private final EntityManager entityManager;

    public CommentRepositoryAdapter(CommentJpaRepository jpaRepository, EntityManager entityManager) {
        this.jpaRepository = jpaRepository;
        this.entityManager = entityManager;
    }

    @Override
    public IssueComment save(IssueComment comment) {
        return jpaRepository.saveAndFlush(comment);
    }

    @Override
    public Optional<IssueComment> findById(UUID id) {
        return jpaRepository.findById(id);
    }

    @Override
    public List<IssueComment> findPage(UUID issueId, Keyset after, int fetchSize) {
        String jpql = "select c from IssueComment c where c.issueId = :issueId"
                + KeysetJpql.after("c", "createdAt", false, after)
                + KeysetJpql.orderBy("c", "createdAt", false);   // idx_issue_comments_issue_created (V8)
        TypedQuery<IssueComment> query = entityManager.createQuery(jpql, IssueComment.class)
                .setParameter("issueId", issueId);
        return KeysetJpql.bind(query, after, fetchSize).getResultList();
    }

    @Override
    public boolean updateBodyIfVersionMatches(UUID id, String body, long expectedVersion) {
        return jpaRepository.updateBodyIfVersionMatches(id, body, expectedVersion, Instant.now()) > 0;
    }

    @Override
    public void delete(IssueComment comment) {
        jpaRepository.delete(comment);
        jpaRepository.flush();
    }
}
