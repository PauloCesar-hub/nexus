package com.nexus.api.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PublicEndpointsTest {

    @ParameterizedTest
    @CsvSource({
            "POST, /auth/register",
            "POST, /auth/login",
            "POST, /auth/verify-email",
            "POST, /auth/password/forgot",
            "POST, /auth/password/reset",
            "POST, /auth/refresh",
            "POST, /auth/logout",
            "GET,  /ws",
            "GET,  /actuator/health",
            "GET,  /actuator/health/liveness",
            "GET,  /actuator/health/readiness"
    })
    void allowlisted(String method, String path) {
        assertThat(PublicEndpoints.isPublic(method, path)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
            "GET,    /auth/login",               // right path, wrong method
            "PUT,    /auth/register",
            "OPTIONS,/auth/login",               // no CORS yet - preflight is not public
            "POST,   /auth/login/",              // trailing slash is a different path
            "POST,   /auth/loginx",              // no prefix matching
            "GET,    /auth/refresh",             // public only as POST
            "POST,   /auth/password",            // no prefix matching on /auth/password/*
            "POST,   /me/password",              // the authenticated twin of reset
            "GET,    /me",
            "GET,    /actuator/healthx",
            "GET,    /actuator/health/../env",   // even if canonical check were skipped
            "GET,    /actuator/health/a/b",
            "POST,   /actuator/health",
            "GET,    /actuator/prometheus",
            "GET,    /actuator/info",
            "GET,    /",
            "get,    /actuator/health"           // methods are case-sensitive per RFC 9110
    })
    void everythingElseIsProtected(String method, String path) {
        assertThat(PublicEndpoints.isPublic(method, path)).isFalse();
    }
}
