package com.nexus.api.identity.application.command;

/**
 * Input to {@code RegisterUserService}. A plain carrier - validation of
 * "is this a well-formed request" happens at the REST boundary
 * (bean validation on the DTO); validation of "is this a valid domain
 * state" happens in {@code Email.of(...)} and {@code User.register(...)}.
 */
public record RegisterUserCommand(String email, String rawPassword, String displayName) {
}
