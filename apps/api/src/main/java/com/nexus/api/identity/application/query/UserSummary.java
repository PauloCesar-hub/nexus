package com.nexus.api.identity.application.query;

import java.util.UUID;

/** What other contexts may know about a user: id, email, display name. */
public record UserSummary(UUID id, String email, String displayName) {
}
