package com.nexus.api.project.interfaces.rest;

import com.nexus.api.project.application.query.ProjectMemberView;
import java.time.Instant;
import java.util.UUID;

public record ProjectMemberResponse(UUID userId, String email, String displayName, Instant joinedAt) {

    public static ProjectMemberResponse from(ProjectMemberView view) {
        return new ProjectMemberResponse(view.userId(), view.email(), view.displayName(), view.joinedAt());
    }
}
