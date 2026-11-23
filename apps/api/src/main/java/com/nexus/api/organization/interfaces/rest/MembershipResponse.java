package com.nexus.api.organization.interfaces.rest;

import java.util.UUID;

/** Result of adding a member or changing their role. */
public record MembershipResponse(UUID userId, String role) {
}
