package com.nexus.api.identity.application.service;

/** Lost a race: another request linked the same (issuer, subject) first. Callers re-read the link. */
public class ExternalIdentityAlreadyLinkedException extends RuntimeException {

    public ExternalIdentityAlreadyLinkedException() {
        super("external identity already linked");
    }
}
