package com.nexus.api.team.infrastructure.persistence;

import com.nexus.api.shared.domain.pagination.Keyset;
import com.nexus.api.shared.infrastructure.persistence.KeysetJpql;
import com.nexus.api.shared.infrastructure.persistence.UniqueConstraints;
import com.nexus.api.team.application.service.TeamSlugTakenException;
import com.nexus.api.team.application.service.TeamVersionConflictException;
import com.nexus.api.team.domain.model.Team;
import com.nexus.api.team.domain.model.TeamMembership;
import com.nexus.api.team.domain.repository.TeamRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Repository;

@Repository
public class TeamRepositoryAdapter implements TeamRepository {

    private final TeamJpaRepository jpa;
    private final EntityManager entityManager;
    private final JdbcTemplate jdbc;

    public TeamRepositoryAdapter(TeamJpaRepository jpa, EntityManager entityManager, JdbcTemplate jdbc) {
        this.jpa = jpa;
        this.entityManager = entityManager;
        this.jdbc = jdbc;
    }

    @Override
    public Team save(Team team) {
        try {
            return jpa.saveAndFlush(team);
        } catch (DataIntegrityViolationException ex) {
            if (UniqueConstraints.isViolationOf(ex, "uq_teams_organization_slug")) {
                throw new TeamSlugTakenException();
            }
            throw ex;
        } catch (ObjectOptimisticLockingFailureException ex) {
            throw new TeamVersionConflictException(null);   // rollback-only now; our copy is stale
        }
    }

    @Override
    public Optional<Team> findById(UUID id) {
        return jpa.findById(id);
    }

    @Override
    public Optional<Team> lock(UUID id) {
        Team team = entityManager.find(Team.class, id);
        if (team == null) {
            return Optional.empty();
        }
        entityManager.refresh(team, LockModeType.PESSIMISTIC_WRITE);
        return Optional.of(team);
    }

    @Override
    public List<Team> findPage(UUID organizationId, Keyset after, int fetchSize) {
        String jpql = "select t from Team t where t.organizationId = :organizationId"
                + KeysetJpql.after("t", "createdAt", false, after)
                + KeysetJpql.orderBy("t", "createdAt", false);
        return KeysetJpql.bind(entityManager.createQuery(jpql, Team.class)
                .setParameter("organizationId", organizationId), after, fetchSize).getResultList();
    }

    @Override
    public List<TeamMembership> members(UUID teamId) {
        return jdbc.query("SELECT user_id, added_at FROM team_members WHERE team_id = ? ORDER BY added_at, user_id",
                (rs, i) -> new TeamMembership(rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant()), teamId);
    }

    @Override
    public boolean hasMember(UUID teamId, UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM team_members WHERE team_id = ? AND user_id = ?)",
                Boolean.class, teamId, userId));
    }

    @Override
    public long countMembers(UUID teamId) {
        Long count = jdbc.queryForObject("SELECT count(*) FROM team_members WHERE team_id = ?", Long.class, teamId);
        return count == null ? 0 : count;
    }

    @Override
    public boolean addMember(UUID teamId, UUID userId, UUID organizationMembershipId) {
        return jdbc.update("INSERT INTO team_members (team_id, user_id, organization_member_id) VALUES (?, ?, ?) "
                + "ON CONFLICT DO NOTHING", teamId, userId, organizationMembershipId) == 1;
    }

    @Override
    public boolean removeMember(UUID teamId, UUID userId) {
        return jdbc.update("DELETE FROM team_members WHERE team_id = ? AND user_id = ?", teamId, userId) == 1;
    }
}
