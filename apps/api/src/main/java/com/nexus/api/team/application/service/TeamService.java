package com.nexus.api.team.application.service;

import com.nexus.api.identity.application.query.UserDirectory;
import com.nexus.api.identity.application.query.UserSummary;
import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.organization.application.service.OrganizationPermission;
import com.nexus.api.shared.application.pagination.Pagination;
import com.nexus.api.shared.application.pagination.Slice;
import com.nexus.api.shared.domain.pagination.Keyset;
import com.nexus.api.team.application.event.TeamArchived;
import com.nexus.api.team.application.event.TeamCreated;
import com.nexus.api.team.application.event.TeamMemberAdded;
import com.nexus.api.team.application.event.TeamMemberRemoved;
import com.nexus.api.team.application.event.TeamRestored;
import com.nexus.api.team.application.event.TeamUpdated;
import com.nexus.api.team.domain.model.Team;
import com.nexus.api.team.domain.model.TeamMembership;
import com.nexus.api.team.domain.repository.TeamRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Teams of an organization (ROADMAP 8.4, ADR-041). Every member of the
 * organization sees its teams; {@code team.manage} (OWNER, ADMIN) changes
 * them. A team member must be - and stays only while - a member of the
 * organization: the row references the organization membership, which
 * cascades on removal (the V19 pattern), and adding locks that membership.
 */
@Service
public class TeamService {

    public static final int MAX_MEMBERS = 200;

    private final OrganizationAccessService organizations;
    private final UserDirectory users;
    private final TeamRepository teams;
    private final ApplicationEventPublisher events;

    public TeamService(OrganizationAccessService organizations, UserDirectory users, TeamRepository teams,
                       ApplicationEventPublisher events) {
        this.organizations = organizations;
        this.users = users;
        this.teams = teams;
        this.events = events;
    }

    @Transactional
    public Team create(UUID organizationId, UUID callerId, String name, String slug, String description) {
        organizations.requirePermission(organizationId, callerId, OrganizationPermission.TEAM_MANAGE);
        Instant now = Instant.now();
        Team team = teams.save(Team.create(organizationId, name, slug, description, now));
        events.publishEvent(new TeamCreated(organizationId, team.id(), now));
        return team;
    }

    @Transactional(readOnly = true)
    public Slice<Team> list(UUID organizationId, UUID callerId, Integer requestedLimit, String cursor) {
        organizations.getForMember(organizationId, callerId);
        int limit = Pagination.limit(requestedLimit);
        String fingerprint = Pagination.fingerprint("teams", organizationId);
        Keyset after = Pagination.decode(cursor, fingerprint);
        List<Team> page = teams.findPage(organizationId, after, limit + 1);
        return Pagination.slice(page, limit, t -> new Keyset(t.createdAt(), t.id()), fingerprint);
    }

    @Transactional(readOnly = true)
    public Team get(UUID organizationId, UUID teamId, UUID callerId) {
        organizations.getForMember(organizationId, callerId);
        return teamOf(organizationId, teamId);
    }

    @Transactional
    public Team update(UUID organizationId, UUID teamId, UUID callerId, long expectedVersion, String name,
                       String description) {
        organizations.requirePermission(organizationId, callerId, OrganizationPermission.TEAM_MANAGE);
        Team team = teamOf(organizationId, teamId);
        if (team.version() != expectedVersion) {
            throw new TeamVersionConflictException(team.version());
        }
        Instant now = Instant.now();
        team.update(name, description, now);
        Team saved = teams.save(team);
        events.publishEvent(new TeamUpdated(organizationId, saved.id(), now));
        return saved;
    }

    @Transactional
    public Team archive(UUID organizationId, UUID teamId, UUID callerId) {
        organizations.requirePermission(organizationId, callerId, OrganizationPermission.TEAM_MANAGE);
        Team team = teamOf(organizationId, teamId);
        Instant now = Instant.now();
        if (!team.archive(now)) {
            return team;   // idempotent: nothing to record
        }
        Team saved = teams.save(team);
        events.publishEvent(new TeamArchived(organizationId, saved.id(), now));
        return saved;
    }

    @Transactional
    public Team restore(UUID organizationId, UUID teamId, UUID callerId) {
        organizations.requirePermission(organizationId, callerId, OrganizationPermission.TEAM_MANAGE);
        Team team = teamOf(organizationId, teamId);
        Instant now = Instant.now();
        if (!team.restore(now)) {
            return team;
        }
        Team saved = teams.save(team);
        events.publishEvent(new TeamRestored(organizationId, saved.id(), now));
        return saved;
    }

    @Transactional(readOnly = true)
    public List<TeamMemberView> members(UUID organizationId, UUID teamId, UUID callerId) {
        organizations.getForMember(organizationId, callerId);
        Team team = teamOf(organizationId, teamId);
        List<TeamMembership> memberships = teams.members(team.id());
        Map<UUID, UserSummary> summaries = users.summariesOf(memberships.stream().map(TeamMembership::userId).toList());
        return memberships.stream().map(m -> {
            UserSummary user = summaries.get(m.userId());
            return new TeamMemberView(m.userId(), user == null ? null : user.email(),
                    user == null ? null : user.displayName(), m.addedAt());
        }).toList();
    }

    /**
     * Idempotent (PUT). Locks the TEAM row (archived check + member cap cannot race)
     * and the person's organization MEMBERSHIP (they cannot be removed from the
     * organization between this check and the commit - the cascade then takes the row).
     */
    @Transactional
    public boolean addMember(UUID organizationId, UUID teamId, UUID callerId, UUID userId) {
        organizations.requirePermission(organizationId, callerId, OrganizationPermission.TEAM_MANAGE);
        teamOf(organizationId, teamId);
        Team team = teams.lock(teamId).orElseThrow(TeamNotFoundException::new);
        team.requireActive();
        UUID membershipId = organizations.lockMembershipId(organizationId, userId)
                .orElseThrow(NotAnOrganizationMemberException::new);
        if (teams.hasMember(team.id(), userId)) {
            return false;
        }
        if (teams.countMembers(team.id()) >= MAX_MEMBERS) {
            throw new TeamMemberLimitReachedException();
        }
        boolean added = teams.addMember(team.id(), userId, membershipId);
        if (added) {
            events.publishEvent(new TeamMemberAdded(organizationId, team.id(), userId, Instant.now()));
        }
        return added;
    }

    /** Idempotent (DELETE). Allowed on archived teams too: removing people never needs a restore. */
    @Transactional
    public boolean removeMember(UUID organizationId, UUID teamId, UUID callerId, UUID userId) {
        organizations.requirePermission(organizationId, callerId, OrganizationPermission.TEAM_MANAGE);
        Team team = teamOf(organizationId, teamId);
        boolean removed = teams.removeMember(team.id(), userId);
        if (removed) {
            events.publishEvent(new TeamMemberRemoved(organizationId, team.id(), userId, Instant.now()));
        }
        return removed;
    }

    private Team teamOf(UUID organizationId, UUID teamId) {
        return teams.findById(teamId)
                .filter(t -> t.organizationId().equals(organizationId))
                .orElseThrow(TeamNotFoundException::new);
    }
}
