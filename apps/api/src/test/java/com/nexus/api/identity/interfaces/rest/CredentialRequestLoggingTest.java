package com.nexus.api.identity.interfaces.rest;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class CredentialRequestLoggingTest {

    @Test
    void credentialRequestBodiesOmitSecretsFromDiagnosticOutput() {
        String secret = "credential-value";
        List<Object> requests = List.of(
                new RegisterRequest("person@example.com", secret, "Person"),
                new LoginRequest("person@example.com", secret),
                new ChangePasswordRequest(secret, secret),
                new ResetPasswordRequest(secret, secret),
                new DeactivateAccountRequest(secret),
                new VerifyEmailRequest(secret),
                new RefreshRequest(secret));

        assertThat(requests).allSatisfy(request -> assertThat(request.toString()).doesNotContain(secret));
    }
}
