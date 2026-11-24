package com.nexus.api.project.infrastructure.persistence;

import com.nexus.api.project.application.service.AlreadyProjectMemberException;
import com.nexus.api.project.domain.model.ProjectMember;
import com.nexus.api.project.domain.repository.ProjectMemberRepository;
import com.nexus.api.shared.domain.pagination.Keyset;
import com.nexus.api.shared.infrastructure.persistence.KeysetJpql;
import com.nexus.api.shared.infrastructure.persistence.UniqueConstraints;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;

@Repository
public class ProjectMemberRepositoryAdapter implements ProjectMemberRepository {

    private final ProjectMemberJpaRepository jpaRepository;
    private final EntityManager entityManager;

    public ProjectMemberRepositoryAdapter(ProjectMemberJpaRepository jpaRepository, EntityManager entityManager) {
        this.jpaRepository = jpaRepository;
        this.entityManager = entityManager;
    }

    @Override
    public ProjectMember save(ProjectMember member) {
        try {
            return jpaRepository.saveAndFlush(member);
        } catch (DataIntegrityViolationException ex) {
            if (UniqueConstraints.isViolationOf(ex, "uq_project_members_project_user")) {
                throw new AlreadyProjectMemberException();
            }
            throw ex;
        }
    }

    @Override
    public boolean existsByProjectIdAndUserId(UUID projectId, UUID userId) {
        return jpaRepository.existsByProjectIdAndUserId(projectId, userId);
    }

    @Override
    public Optional<ProjectMember> findByProjectIdAndUserId(UUID projectId, UUID userId) {
        return jpaRepository.findByProjectIdAndUserId(projectId, userId);
    }

    @Override
    public void delete(ProjectMember member) {
        jpaRepository.delete(member);
        jpaRepository.flush();
    }

    @Override
    public List<ProjectMember> findPage(UUID projectId, Keyset after, int fetchSize) {
        String jpql = "select m from ProjectMember m where m.projectId = :projectId"
                + KeysetJpql.after("m", "createdAt", false, after)
                + KeysetJpql.orderBy("m", "createdAt", false);   // idx_project_members_project_created (V6)
        TypedQuery<ProjectMember> query = entityManager.createQuery(jpql, ProjectMember.class)
                .setParameter("projectId", projectId);
        return KeysetJpql.bind(query, after, fetchSize).getResultList();
    }

    @Override
    public int deleteAllForUserInOrganization(UUID organizationId, UUID userId, java.time.Instant before) {
        return jpaRepository.deleteAllForUserInOrganization(organizationId, userId, before);
    }
}
