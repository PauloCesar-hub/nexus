package com.nexus.api.identity.application.query;

import java.util.UUID;

/** Read model of the authenticated user, loaded fresh from the database. */
public record CurrentUser(UUID id, String email, String displayName, boolean emailVerified) {
}
