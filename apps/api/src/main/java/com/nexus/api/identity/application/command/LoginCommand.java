package com.nexus.api.identity.application.command;

/**
 * Input to {@code LoginService}.
 */
public record LoginCommand(String email, String rawPassword) {
}
