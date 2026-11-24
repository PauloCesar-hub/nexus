package com.nexus.api.identity.interfaces.rest;

import java.util.UUID;

public record MeResponse(UUID userId, String email, String displayName, boolean emailVerified) {
}
