package com.nexus.api.identity.interfaces.rest;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DeactivateAccountRequest(@NotBlank @Size(max = 256) String currentPassword) {

    @Override
    public String toString() {
        return "DeactivateAccountRequest[***]";
    }
}
