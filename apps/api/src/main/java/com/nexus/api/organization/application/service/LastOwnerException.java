package com.nexus.api.organization.application.service;

/** The change would leave the organization without any OWNER -> 409 last_owner (ADR-013). */
public class LastOwnerException extends RuntimeException {

    public LastOwnerException() {
        super("An organization must keep at least one OWNER. Promote another member to OWNER first.");
    }
}
