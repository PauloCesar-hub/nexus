package com.nexus.api.identity.application.service;

/**
 * What a VERIFIED external token says about its holder (ADR-021). Built by
 * the infrastructure validator only after signature, issuer, audience and
 * expiry checks passed.
 */
public record ExternalIdentityAssertion(String issuer, String subject, String email, boolean emailVerified,
                                        String displayName) {
}
