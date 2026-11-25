package com.nexus.api.team.domain.repository;

import com.nexus.api.shared.domain.pagination.Keyset;
import com.nexus.api.team.domain.model.Team;
import com.nexus.api.team.domain.model.TeamMembership;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TeamRepository {

    /**
     * Inserts or updates and flushes.
     *
     * @throws com.nexus.api.team.application.service.TeamSlugTakenException on uq_teams_organization_slug
     * @throws com.nexus.api.team.application.service.TeamVersionConflictException if a concurrent update won
     */
    Team save(Team team);

    Optional<Team> findById(UUID id);

    /** SELECT ... FOR UPDATE, re-read: member changes of one team serialize here (the member cap, ADR-013). */
    Optional<Team> lock(UUID id);

    /** Oldest first, keyset on (created_at, id). */
    List<Team> findPage(UUID organizationId, Keyset after, int fetchSize);

    /** Oldest first. Bounded: {@code TeamService.MAX_MEMBERS}. */
    List<TeamMembership> members(UUID teamId);

    boolean hasMember(UUID teamId, UUID userId);

    long countMembers(UUID teamId);

    /** Idempotent: {@code ON CONFLICT DO NOTHING}. @return true if the person was not a member before */
    boolean addMember(UUID teamId, UUID userId, UUID organizationMembershipId);

    /** Idempotent. @return true if the person was a member */
    boolean removeMember(UUID teamId, UUID userId);
}
