package com.nexus.api.project.domain.repository;

import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.valueobject.ProjectKey;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProjectRepository {

    Optional<Project> findById(UUID id);

    void refresh(Project project);

    /** Locks the active project until commit to serialize content writes with archiving. */
    boolean lockActive(UUID id);

    boolean existsByOrganizationIdAndKey(UUID organizationId, ProjectKey key);

    Project save(Project project);

    /**
     * Keyset page (ADR-012) of the organization's projects {@code userId} may
     * see, newest first (ADR-014): all of them when {@code seesAll}, otherwise
     * ORGANIZATION ones plus PRIVATE ones they are a member of. {@code archived}
     * selects archived projects instead of active ones (ADR-017). {@code text} (null = all) must
     * appear in the name or the key, ignoring case and common accents (ADR-075).
     */
    List<Project> findPageVisibleTo(UUID organizationId, UUID userId, boolean seesAll, boolean archived, String text,
                                    Keyset after, int fetchSize);

    /**
     * Atomically takes the next issue number of the project (ADR-018): one
     * UPDATE ... RETURNING, row-locked, in the CALLER's transaction - so a
     * rolled-back issue creation gives the number back.
     */
    int takeNextIssueNumber(UUID projectId);

    Optional<Project> findByOrganizationIdAndKey(UUID organizationId, ProjectKey key);
}
