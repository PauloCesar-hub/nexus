package com.nexus.api.identity.application.service;

import com.nexus.api.shared.domain.StateConflictException;

public class EmailAlreadyVerifiedException extends StateConflictException {

    public EmailAlreadyVerifiedException() {
        super("email_already_verified", "This e-mail address is already verified.");
    }
}
