package com.nexus.api;

import com.nexus.api.identity.infrastructure.security.JwtProperties;
import com.nexus.api.identity.infrastructure.security.OidcProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * NEXUS API Core.
 *
 * <p>Modular monolith entry point. Bounded contexts (identity, organization,
 * project, issue, ...) live as sibling top-level packages under
 * {@code com.nexus.api}, each internally structured as
 * domain / application / infrastructure / interfaces.
 *
 * <p>See {@code docs/adr/ADR-001-modular-monolith.md} for why this shape was
 * chosen over starting with microservices, and
 * {@code docs/architecture/system-context.md} for the C4 context view.
 */
@SpringBootApplication
@EnableConfigurationProperties({JwtProperties.class, OidcProperties.class})
public class NexusApplication {

    public static void main(String[] args) {
        SpringApplication.run(NexusApplication.class, args);
    }
}
