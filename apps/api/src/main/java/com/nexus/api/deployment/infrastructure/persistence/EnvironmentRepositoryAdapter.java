package com.nexus.api.deployment.infrastructure.persistence;

import com.nexus.api.deployment.application.service.EnvironmentNameTakenException;
import com.nexus.api.deployment.application.service.EnvironmentVersionConflictException;
import com.nexus.api.deployment.domain.model.Environment;
import com.nexus.api.deployment.domain.repository.EnvironmentRepository;
import com.nexus.api.shared.infrastructure.persistence.UniqueConstraints;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Repository;

@Repository
public class EnvironmentRepositoryAdapter implements EnvironmentRepository {

    private final EnvironmentJpaRepository jpa;

    public EnvironmentRepositoryAdapter(EnvironmentJpaRepository jpa) {
        this.jpa = jpa;
    }

    /** saveAndFlush: the INSERT/UPDATE runs HERE, so its violations are translated here (ROADMAP 1.3). */
    @Override
    public Environment save(Environment environment) {
        try {
            return jpa.saveAndFlush(environment);
        } catch (DataIntegrityViolationException ex) {
            if (UniqueConstraints.isViolationOf(ex, "uq_environments_project_name")) {
                throw new EnvironmentNameTakenException();
            }
            throw ex;
        } catch (ObjectOptimisticLockingFailureException ex) {
            // Someone updated it between our read (version check passed) and this flush. The
            // transaction is rollback-only and our copy is stale: no reliable current version to report.
            throw new EnvironmentVersionConflictException(null);
        }
    }

    @Override
    public Optional<Environment> findById(UUID id) {
        return jpa.findById(id);
    }

    @Override
    public List<Environment> findByProject(UUID projectId, boolean includeArchived) {
        return jpa.findByProject(projectId, includeArchived);
    }

    @Override
    public long countByProject(UUID projectId) {
        return jpa.countByProjectId(projectId);
    }
}
