package com.nexus.api.identity.interfaces.rest;

/** Login and refresh answer (ADR-020): a short-lived access token plus the next refresh token. */
public record LoginResponse(String accessToken, String tokenType, long expiresInSeconds, String refreshToken,
                            long refreshExpiresInSeconds) {

    @Override
    public String toString() {
        return "LoginResponse[tokenType=" + tokenType + ", expiresInSeconds=" + expiresInSeconds + "]";
    }
}
