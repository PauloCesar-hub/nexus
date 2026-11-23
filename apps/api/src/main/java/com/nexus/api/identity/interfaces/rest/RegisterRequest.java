package com.nexus.api.identity.interfaces.rest;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank @Email String email,
        @NotBlank @Size(min = 8, max = 72, message = "password must be between 8 and 72 characters") String password,
        @NotBlank @Size(max = 150) String displayName) {
    // Note: BCrypt silently truncates input beyond 72 bytes - capping at 72
    // chars here means the validation error surfaces to the caller instead
    // of BCrypt quietly hashing only a prefix of a longer password.
}
