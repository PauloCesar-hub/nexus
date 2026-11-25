package com.nexus.api.shared.security;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Routes whose handler waits on something slow OUTSIDE the database (the assistant waits
 * seconds for a model, ADR-050). They must never run inside a request-wide transaction:
 * {@link IdempotencyKeyFilter} ignores {@code Idempotency-Key} on them, or every such
 * request would hold a pool connection for its whole duration (ADR-023's pool exhaustion).
 * They change nothing but an audit record, so there is nothing to make idempotent.
 */
public final class LongRunningEndpoints {

    private static final String UUID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    private static final List<Pattern> POST = List.of(
            Pattern.compile("^/projects/" + UUID + "/assistant/questions$"));

    private LongRunningEndpoints() {
    }

    public static boolean isLongRunning(String method, String path) {
        return "POST".equals(method) && POST.stream().anyMatch(p -> p.matcher(path).matches());
    }
}
