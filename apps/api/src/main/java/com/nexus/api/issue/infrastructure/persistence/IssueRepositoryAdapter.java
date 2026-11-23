package com.nexus.api.issue.infrastructure.persistence;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssueStatus;
import com.nexus.api.issue.domain.repository.IssueRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class IssueRepositoryAdapter implements IssueRepository {

    private final IssueJpaRepository jpaRepository;

    public IssueRepositoryAdapter(IssueJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public Optional<Issue> findById(UUID id) {
        return jpaRepository.findById(id);
    }

    @Override
    public Issue save(Issue issue) {
        return jpaRepository.save(issue);
    }

    @Override
    public boolean updateStatusIfVersionMatches(UUID id, IssueStatus newStatus, long expectedVersion) {
        return jpaRepository.updateStatusIfVersionMatches(id, newStatus, expectedVersion, Instant.now()) > 0;
    }
}
