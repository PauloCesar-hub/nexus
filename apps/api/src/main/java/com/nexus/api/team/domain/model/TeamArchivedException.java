package com.nexus.api.team.domain.model;

import com.nexus.api.shared.domain.StateConflictException;

/** 409 team_archived: restore it first (ADR-041). */
public class TeamArchivedException extends StateConflictException {

    public TeamArchivedException() {
        super("team_archived", "This team is archived. Restore it to change it.");
    }
}
