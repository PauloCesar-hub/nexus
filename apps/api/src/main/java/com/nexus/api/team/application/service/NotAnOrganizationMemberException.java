package com.nexus.api.team.application.service;

import com.nexus.api.shared.domain.DomainValidationException;

/** 400: only members of the organization can be in its teams. */
public class NotAnOrganizationMemberException extends DomainValidationException {

    public NotAnOrganizationMemberException() {
        super("Only members of this organization can be added to its teams.");
    }
}
