package com.nexus.api.project.infrastructure.persistence;

import com.nexus.api.project.application.service.ProjectKeyAlreadyInUseException;
import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.repository.ProjectRepository;
import com.nexus.api.project.domain.valueobject.ProjectKey;
import com.nexus.api.shared.infrastructure.persistence.UniqueConstraints;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;

@Repository
public class ProjectRepositoryAdapter implements ProjectRepository {

    private final ProjectJpaRepository jpaRepository;

    public ProjectRepositoryAdapter(ProjectJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public Optional<Project> findById(UUID id) {
        return jpaRepository.findById(id);
    }

    @Override
    public boolean existsByOrganizationIdAndKey(UUID organizationId, ProjectKey key) {
        return jpaRepository.existsByOrganizationIdAndKey(organizationId, key);
    }

    /**
     * Flushes so a concurrent duplicate surfaces HERE, as the same exception
     * the service's pre-check throws (409), not at commit as a 500.
     * See {@link UniqueConstraints}.
     */
    @Override
    public Project save(Project project) {
        try {
            return jpaRepository.saveAndFlush(project);
        } catch (DataIntegrityViolationException ex) {
            if (UniqueConstraints.isViolationOf(ex, "uq_projects_org_key")) {
                throw new ProjectKeyAlreadyInUseException(project.key().value());
            }
            throw ex;
        }
    }
}
