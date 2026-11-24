package com.nexus.api.project.domain.repository;

import com.nexus.api.project.domain.model.ProjectMember;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Deliberately just {@code save} - nothing queries project membership yet
 * (see {@code ProjectMember}'s Javadoc). Add the query methods a real
 * caller needs when that caller exists, not before.
 */
public interface ProjectMemberRepository {

    /** Translates a concurrent duplicate into the same 409 as the pre-check (ROADMAP 1.3). */
    ProjectMember save(ProjectMember member);

    boolean existsByProjectIdAndUserId(UUID projectId, UUID userId);

    Optional<ProjectMember> findByProjectIdAndUserId(UUID projectId, UUID userId);

    void delete(ProjectMember member);

    /** Keyset page (ADR-012) of a project's members, oldest first. */
    List<ProjectMember> findPage(UUID projectId, Keyset after, int fetchSize);

    /** Removes the user from every project of the organization (they left / were removed from it). */
    /** Memberships created at or before {@code before} only: a re-join after that keeps its new ones (ADR-025). */
    int deleteAllForUserInOrganization(UUID organizationId, UUID userId, java.time.Instant before);
}
