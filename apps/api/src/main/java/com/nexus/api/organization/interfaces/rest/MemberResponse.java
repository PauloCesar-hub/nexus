package com.nexus.api.organization.interfaces.rest;

import com.nexus.api.organization.application.query.MemberView;
import java.time.Instant;
import java.util.UUID;

public record MemberResponse(UUID userId, String email, String displayName, String role, Instant joinedAt) {

    public static MemberResponse from(MemberView view) {
        return new MemberResponse(view.userId(), view.email(), view.displayName(), view.role(), view.joinedAt());
    }
}
