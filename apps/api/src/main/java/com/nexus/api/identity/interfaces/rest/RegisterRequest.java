package com.nexus.api.identity.interfaces.rest;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank @Email String email,
        // Coarse payload bound only. The real rules (min length, 72-byte BCrypt
        // limit, allowed characters) live in the domain: PlainPassword, ADR-007.
        @NotBlank @Size(max = 256) String password,
        @NotBlank @Size(max = 150) String displayName) {

    @Override
    public String toString() {
        return "RegisterRequest[***]";
    }
}
