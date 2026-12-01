package com.nexus.api.issue.infrastructure.persistence;

import com.nexus.api.issue.application.service.LabelNameTakenException;
import com.nexus.api.issue.domain.model.Label;
import com.nexus.api.issue.domain.repository.LabelRepository;
import com.nexus.api.shared.infrastructure.persistence.UniqueConstraints;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;

@Repository
public class LabelRepositoryAdapter implements LabelRepository {

    private final LabelJpaRepository jpaRepository;
    private final EntityManager entityManager;

    public LabelRepositoryAdapter(LabelJpaRepository jpaRepository, EntityManager entityManager) {
        this.jpaRepository = jpaRepository;
        this.entityManager = entityManager;
    }

    @Override
    public Label save(Label label) {
        try {
            return jpaRepository.saveAndFlush(label);
        } catch (DataIntegrityViolationException ex) {
            if (UniqueConstraints.isViolationOf(ex, "uq_issue_labels_project_lower_name")) {
                throw new LabelNameTakenException();
            }
            throw ex;
        }
    }

    @Override
    public Optional<Label> findById(UUID id) {
        return jpaRepository.findById(id);
    }

    @Override
    public List<Label> findByProject(UUID projectId) {
        return jpaRepository.findByProject(projectId);
    }

    @Override
    public Optional<Label> findByProjectAndName(UUID projectId, String name) {
        return jpaRepository.findByProjectAndName(projectId, name);
    }

    @Override
    public void delete(Label label) {
        jpaRepository.delete(label);
        jpaRepository.flush();
    }

    @Override
    public boolean attach(UUID issueId, UUID labelId) {
        return jpaRepository.attach(issueId, labelId) == 1;
    }

    @Override
    public boolean detach(UUID issueId, UUID labelId) {
        return jpaRepository.detach(issueId, labelId) == 1;
    }

    @Override
    public Map<UUID, List<Label>> labelsOfIssues(Collection<UUID> issueIds) {
        Map<UUID, List<Label>> byIssue = new HashMap<>();
        if (issueIds.isEmpty()) {
            return byIssue;
        }
        List<Object[]> rows = entityManager.createQuery(
                        "select a.issueId, l from IssueLabelAssignment a join Label l on l.id = a.labelId "
                                + "where a.issueId in :issueIds order by lower(l.name), l.id", Object[].class)
                .setParameter("issueIds", issueIds)
                .getResultList();
        for (Object[] row : rows) {
            byIssue.computeIfAbsent((UUID) row[0], k -> new ArrayList<>()).add((Label) row[1]);
        }
        return byIssue;
    }
}
