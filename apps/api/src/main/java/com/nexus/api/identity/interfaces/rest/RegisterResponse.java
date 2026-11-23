package com.nexus.api.identity.interfaces.rest;

import java.util.UUID;

public record RegisterResponse(UUID id, String email, String displayName) {
}
