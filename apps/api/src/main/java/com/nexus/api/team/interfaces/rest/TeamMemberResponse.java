package com.nexus.api.team.interfaces.rest;

import com.nexus.api.team.application.service.TeamMemberView;
import java.time.Instant;
import java.util.UUID;

public record TeamMemberResponse(UUID userId, String email, String displayName, Instant addedAt) {

    static TeamMemberResponse from(TeamMemberView v) {
        return new TeamMemberResponse(v.userId(), v.email(), v.displayName(), v.addedAt());
    }
}
