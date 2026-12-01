package com.nexus.api.project.infrastructure.persistence;

import com.nexus.api.project.application.service.ProjectKeyAlreadyInUseException;
import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.model.ProjectVisibility;
import com.nexus.api.project.domain.repository.ProjectRepository;
import com.nexus.api.project.domain.valueobject.ProjectKey;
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
public class ProjectRepositoryAdapter implements ProjectRepository {

    /** Same length, letter by letter. PostgreSQL's unaccent would need an extension. */
    static final String ACCENTED = "áàâãäåéèêëíìîïóòôõöúùûüçñ"
            + "ÁÀÂÃÄÅÉÈÊËÍÌÎÏÓÒÔÕÖÚÙÛÜÇÑ";
    static final String UNACCENTED = "aaaaaaeeeeiiiiooooouuuucn"
            + "aaaaaaeeeeiiiiooooouuuucn";

    private final ProjectJpaRepository jpaRepository;
    private final EntityManager entityManager;

    public ProjectRepositoryAdapter(ProjectJpaRepository jpaRepository, EntityManager entityManager) {
        this.jpaRepository = jpaRepository;
        this.entityManager = entityManager;
    }

    @Override
    public List<Project> findPageVisibleTo(UUID organizationId, UUID userId, boolean seesAll, boolean archived,
                                           String text, Keyset after, int fetchSize) {
        // Paged by idx_projects_org_created (V3); the membership semi-join is
        // answered by uq_project_members_project_user (project_id, user_id).
        String visibility = seesAll ? "" : " and (p.visibility = :organizationWide or exists ("
                + "select pm.id from ProjectMember pm where pm.projectId = p.id and pm.userId = :userId))";
        String jpql = "select p from Project p where p.organizationId = :organizationId"
                + (archived ? " and p.archivedAt is not null" : " and p.archivedAt is null") + visibility
                + (text == null ? "" : " and (" + plain("p.name") + " like " + plain(":text") + " escape '!'"
                + " or " + plain("cast(p.key as string)") + " like " + plain(":text") + " escape '!')")
                + KeysetJpql.after("p", "createdAt", true, after)
                + KeysetJpql.orderBy("p", "createdAt", true);
        TypedQuery<Project> query = entityManager.createQuery(jpql, Project.class)
                .setParameter("organizationId", organizationId);
        if (!seesAll) {
            query.setParameter("organizationWide", ProjectVisibility.ORGANIZATION).setParameter("userId", userId);
        }
        if (text != null) {
            query.setParameter("text", "%" + text.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%")
                    .setParameter("accented", ACCENTED).setParameter("unaccented", UNACCENTED);
        }
        return KeysetJpql.bind(query, after, fetchSize).getResultList();
    }

    /**
     * PostgreSQL applies it to BOTH sides, so a letter missing from the list still matches itself.
     * Accents go first: with the C collation, lower() changes only ASCII letters.
     */
    private static String plain(String expression) {
        // The cast only tells Hibernate that the result is text.
        return "lower(cast(function('translate', " + expression + ", :accented, :unaccented) as string))";
    }

    @Override
    public Optional<Project> findById(UUID id) {
        return jpaRepository.findById(id);
    }

    @Override
    public void refresh(Project project) {
        entityManager.refresh(project);
    }

    @Override
    public boolean lockActive(UUID id) {
        return jpaRepository.lockActive(id).isPresent();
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

    @Override
    public int takeNextIssueNumber(UUID projectId) {
        Object taken = entityManager.createNativeQuery("UPDATE projects SET next_issue_number = next_issue_number + 1 "
                        + "WHERE id = :id RETURNING next_issue_number - 1")
                .setParameter("id", projectId)
                .getSingleResult();
        return ((Number) taken).intValue();
    }

    @Override
    public Optional<Project> findByOrganizationIdAndKey(UUID organizationId, ProjectKey key) {
        return jpaRepository.findByOrganizationIdAndKey(organizationId, key);
    }
}
