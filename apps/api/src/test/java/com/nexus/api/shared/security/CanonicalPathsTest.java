package com.nexus.api.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class CanonicalPathsTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "/",
            "/me",
            "/auth/login",
            "/issues/3f2b6c1e-9a4d-4c55-8f0e-2b7d9c1a0e11/status",
            "/organizations/acme-corp",
            "/actuator/health/liveness",
            "/search?q=a"  // query strings never reach here (getRequestURI excludes them), harmless anyway
    })
    void acceptsPlainPaths(String path) {
        assertThat(CanonicalPaths.isCanonical(path)).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "me",                              // not absolute
            "/auth/login/../../me",            // dot-dot traversal into a protected path
            "/auth/login/..",
            "/./me",
            "/me/.",
            "//me",                            // duplicate slash
            "/auth//login",
            "/me;jsessionid=x",                // path parameter
            "/auth/login;/../../me",
            "/auth/register/..;/..;/me",       // Tomcat-style ..; bypass
            "/%2e%2e/me",                      // encoded dot-dot
            "/auth/login/%2E%2E/%2e%2e/me",    // mixed case encoding
            "/auth/login%2f..%2fme",           // encoded slash
            "/me%5c..",                        // encoded backslash
            "/me%3bx",                         // encoded semicolon
            "/%252e%252e/me",                  // double encoding
            "/me%00",                          // encoded NUL
            "/me\\..\\auth",                   // raw backslash
            "/me x",                           // space / control chars
            "/mé"                         // non-ASCII
    })
    void rejectsAnythingThatWouldNeedNormalising(String path) {
        assertThat(CanonicalPaths.isCanonical(path)).isFalse();
    }
}
