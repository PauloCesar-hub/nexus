package com.nexus.api.project.application.query;

import java.util.UUID;

/** What other contexts may show about a project the caller can see. Never the entity (rule R6). */
public record VisibleProject(UUID id, String key, String name) {
}
