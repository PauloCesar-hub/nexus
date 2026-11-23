package com.nexus.api.identity.application.service;

/**
 * Application-level port for password hashing. Implemented in
 * {@code identity.infrastructure.security} (BCrypt today) so that
 * {@code RegisterUserService} / {@code LoginService} never depend on a
 * specific hashing library.
 */
public interface PasswordHasher {

    String hash(String rawPassword);

    boolean matches(String rawPassword, String hash);
}
