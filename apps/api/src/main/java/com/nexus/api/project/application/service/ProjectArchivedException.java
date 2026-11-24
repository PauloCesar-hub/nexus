package com.nexus.api.project.application.service;

import com.nexus.api.shared.domain.StateConflictException;

/** Content writes into an archived project -> 409 project_archived (ADR-017). Restore it first. */
public class ProjectArchivedException extends StateConflictException {

    public ProjectArchivedException() {
        super("project_archived", "This project is archived and read-only. Restore it to make changes.");
    }
}
