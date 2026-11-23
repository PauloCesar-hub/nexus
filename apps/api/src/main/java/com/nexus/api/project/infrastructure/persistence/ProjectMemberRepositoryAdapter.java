package com.nexus.api.project.infrastructure.persistence;

import com.nexus.api.project.domain.model.ProjectMember;
import com.nexus.api.project.domain.repository.ProjectMemberRepository;
import org.springframework.stereotype.Repository;

@Repository
public class ProjectMemberRepositoryAdapter implements ProjectMemberRepository {

    private final ProjectMemberJpaRepository jpaRepository;

    public ProjectMemberRepositoryAdapter(ProjectMemberJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public ProjectMember save(ProjectMember member) {
        return jpaRepository.save(member);
    }
}
