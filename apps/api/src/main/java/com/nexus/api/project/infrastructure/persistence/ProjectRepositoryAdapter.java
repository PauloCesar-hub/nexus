package com.nexus.api.project.infrastructure.persistence;

import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.repository.ProjectRepository;
import com.nexus.api.project.domain.valueobject.ProjectKey;
import java.util.Optional;
import java.util.UUID;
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

    @Override
    public Project save(Project project) {
        return jpaRepository.save(project);
    }
}
