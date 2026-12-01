package com.nexus.api.issue.infrastructure.persistence;

import com.nexus.api.issue.domain.model.Label;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LabelJpaRepository extends JpaRepository<Label, UUID> {

    @Query("select l from Label l where l.projectId = :projectId order by lower(l.name), l.id")
    List<Label> findByProject(@Param("projectId") UUID projectId);

    @Query("select l from Label l where l.projectId = :projectId and lower(l.name) = lower(:name)")
    Optional<Label> findByProjectAndName(@Param("projectId") UUID projectId, @Param("name") String name);

    /** Idempotent even when two requests attach the same label at the same instant. */
    @Modifying
    @Query(nativeQuery = true, value = "INSERT INTO issue_label_assignments (issue_id, label_id) "
            + "VALUES (:issueId, :labelId) ON CONFLICT DO NOTHING")
    int attach(@Param("issueId") UUID issueId, @Param("labelId") UUID labelId);

    @Modifying
    @Query(nativeQuery = true, value = "DELETE FROM issue_label_assignments WHERE issue_id = :issueId "
            + "AND label_id = :labelId")
    int detach(@Param("issueId") UUID issueId, @Param("labelId") UUID labelId);
}
