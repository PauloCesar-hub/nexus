package com.nexus.api.identity.application.service;

import com.nexus.api.shared.domain.StateConflictException;

/** Deactivation would leave an organization without an OWNER (ADR-019). */
public class SoleOwnerException extends StateConflictException {

    public SoleOwnerException() {
        super("sole_owner",
                "You are the only owner of an organization. Transfer ownership before deactivating your account.");
    }
}
