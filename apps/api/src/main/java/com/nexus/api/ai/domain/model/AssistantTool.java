package com.nexus.api.ai.domain.model;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The CLOSED set of tools the model may call (ADR-050). All read-only, all scoped to the
 * project of the request - none takes a project, organization or user id: the scope is
 * fixed by the server, never chosen by the model. Adding one is a code change with tests.
 */
public enum AssistantTool {

    GET_PROJECT("get_project", "Get this project's name, key, description and visibility.", Map.of()),
    GET_ISSUE("get_issue", "Get one issue of this project by its key (e.g. NEX-12) or number (12).",
            Map.of("key", Map.of("type", "string", "description", "Issue key like NEX-12, or just the number"))),
    SEARCH_ISSUES("search_issues", "Search issues of this project, most recently updated first: words in the "
            + "title or description, optionally filtered by status and priority.",
            Map.of("text", Map.of("type", "string", "description", "Words to find, e.g. checkout timeout; quotes "
                            + "for a phrase, -word to exclude"),
                    "statuses", Map.of("type", "array", "items", Map.of("type", "string"),
                            "description", "Any of BACKLOG, TODO, IN_PROGRESS, IN_REVIEW, DONE, CANCELLED"),
                    "priorities", Map.of("type", "array", "items", Map.of("type", "string"),
                            "description", "Any of LOW, MEDIUM, HIGH, CRITICAL"),
                    "limit", Map.of("type", "integer", "description", "1 to 20, default 10"))),
    FIND_RELATED_ISSUES("find_related_issues", "Find issues of this project CLOSE IN MEANING to a text, even "
            + "when they use other words (semantic search), closest first, each with a similarity from 0 to 1. "
            + "Use search_issues for exact words or filters.",
            Map.of("text", Map.of("type", "string", "description", "What to look for, in plain words, e.g. users "
                            + "cannot log in after the update"),
                    "limit", Map.of("type", "integer", "description", "1 to 10, default 5"))),
    GET_INCIDENTS("get_incidents", "List incidents of this project, newest first.",
            Map.of("unresolvedOnly", Map.of("type", "boolean", "description", "Only incidents not yet resolved"),
                    "limit", Map.of("type", "integer", "description", "1 to 20, default 10"))),
    GET_DEPLOYMENTS("get_deployments", "List the latest deployments of this project's environments.",
            Map.of("environment", Map.of("type", "string", "description", "Environment name; omit for all"),
                    "limit", Map.of("type", "integer", "description", "Deployments per environment, 1 to 10, "
                            + "default 5"))),
    GET_METRICS("get_metrics", "The metrics this project monitors (its alert rules, and which have an open "
            + "incident) and, when metric history is enabled, each metric's last/min/max/avg per environment "
            + "over a time window.",
            Map.of("metric", Map.of("type", "string", "description", "One metric name, e.g. http.error_rate; omit "
                            + "for the metrics the alert rules watch"),
                    "window", Map.of("type", "string", "description", "15m, 1h, 6h or 24h; default 1h"))),
    GET_AUDIT_EVENTS("get_audit_events", "List the newest audit events of this project's organization "
            + "(who did what, ids only). Needs the audit.read permission.",
            Map.of("limit", Map.of("type", "integer", "description", "1 to 20, default 10")));

    private final String wireName;
    private final String description;
    private final Map<String, Object> properties;

    AssistantTool(String wireName, String description, Map<String, Object> properties) {
        this.wireName = wireName;
        this.description = description;
        this.properties = properties;
    }

    public String wireName() {
        return wireName;
    }

    public String description() {
        return description;
    }

    /** The argument names this tool accepts; any other is refused. */
    public Set<String> argumentNames() {
        return properties.keySet();
    }

    /** JSON Schema of the arguments. */
    public Map<String, Object> parameters() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("additionalProperties", false);
        return schema;
    }

    /** Exact, case-sensitive match on the wire name: the model's text is never normalised into a tool. */
    public static Optional<AssistantTool> byWireName(String name) {
        return Arrays.stream(values()).filter(t -> t.wireName.equals(name)).findFirst();
    }

    public static List<AssistantTool> all() {
        return List.of(values());
    }
}
