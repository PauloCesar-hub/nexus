package com.nexus.api.issue.domain.repository;

import com.nexus.api.issue.domain.model.Label;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface LabelRepository {

    /** Translates a duplicate (case-insensitive) name into the domain exception (ROADMAP 1.3 pattern). */
    Label save(Label label);

    Optional<Label> findById(UUID id);

    /** All labels of a project, by name (case-insensitive). Projects have a handful - no pagination. */
    List<Label> findByProject(UUID projectId);

    /** Same name, ignoring case, by the same rule as the unique index (V8). */
    Optional<Label> findByProjectAndName(UUID projectId, String name);

    void delete(Label label);

    /** Idempotent: attaching an already attached label is a no-op, also under concurrency. */
    /** @return true if the label was not attached yet (a row was inserted) */
    boolean attach(UUID issueId, UUID labelId);

    /** Idempotent. */
    /** @return true if the label was attached (a row was deleted) */
    boolean detach(UUID issueId, UUID labelId);

    /** ONE query for any number of issues (listings must not load labels per issue). */
    Map<UUID, List<Label>> labelsOfIssues(Collection<UUID> issueIds);
}
