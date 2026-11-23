package com.nexus.api.identity.interfaces.rest;

public record LoginResponse(String accessToken, String tokenType, long expiresInSeconds) {
}
