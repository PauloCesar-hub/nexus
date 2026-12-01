package com.nexus.api.issue.domain.repository;

import com.nexus.api.issue.domain.model.ImportSource;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** Which external items a project already imported (ADR-074). Always inside ONE project. */
public interface IssueImportRefRepository {

    /** Of {@code externalIds}, the ones this project already imported from {@code source}. */
    Set<String> findImported(UUID projectId, ImportSource source, Collection<String> externalIds);

    /** Call with the project row locked. A duplicate is a bug, and fails loudly. */
    void add(UUID projectId, ImportSource source, String externalId, UUID issueId);
}
