package com.nexus.api.shared.config;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * What this instance does (ROADMAP 5.5, ADR-030). One artifact, two roles:
 * <ul>
 *   <li>{@code api}: serves the HTTP API.</li>
 *   <li>{@code worker}: runs the outbox relay and the broker consumers.</li>
 * </ul>
 * {@code nexus.runtime.roles} defaults to {@code api,worker} (one process does
 * everything - dev and small deployments). Scale them apart by running the
 * same image twice with {@code api} and {@code worker}. A deployment with no
 * worker never delivers events: startup logs a WARN for an api-only instance.
 */
@Component
public class RuntimeRoles {

    private static final Logger log = LoggerFactory.getLogger(RuntimeRoles.class);
    private static final Set<String> KNOWN = Set.of("api", "worker");

    private final Set<String> roles;

    public RuntimeRoles(@Value("${nexus.runtime.roles:api,worker}") String configured) {
        this.roles = Arrays.stream(configured.split(",")).map(r -> r.strip().toLowerCase(Locale.ROOT))
                .filter(r -> !r.isEmpty()).collect(Collectors.toUnmodifiableSet());
        if (roles.isEmpty() || !KNOWN.containsAll(roles)) {
            throw new IllegalStateException("nexus.runtime.roles must be a non-empty subset of " + KNOWN
                    + ", got '" + configured + "' (ADR-030)");
        }
        log.info("runtime roles: {}", roles);
        if (!roles.contains("worker")) {
            log.warn("api-only instance: events are written to the outbox but delivered ONLY if a worker "
                    + "instance runs against the same database (ADR-030)");
        }
    }

    public boolean api() {
        return roles.contains("api");
    }

    public boolean worker() {
        return roles.contains("worker");
    }
}
