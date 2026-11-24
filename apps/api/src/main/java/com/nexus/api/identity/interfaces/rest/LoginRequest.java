package com.nexus.api.identity.interfaces.rest;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(@NotBlank @Size(max = 320) String email, @NotBlank @Size(max = 256) String password) {

    @Override
    public String toString() {
        return "LoginRequest[***]";
    }
}
