package com.nexus.api.identity.infrastructure.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nexus.security.jwt")
public record JwtProperties(String secret, long expirationMinutes) {
}
