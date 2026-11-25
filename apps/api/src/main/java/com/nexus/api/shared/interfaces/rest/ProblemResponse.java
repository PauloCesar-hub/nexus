package com.nexus.api.shared.interfaces.rest;

import io.micrometer.core.instrument.Metrics;
import java.util.regex.Pattern;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * Builds the {@code {timestamp, status, error, message}} error body shape
 * used by every exception handler in the project. Extracted once a third
 * handler ({@code OrganizationExceptionHandler}) needed the identical
 * shape as {@code AuthExceptionHandler} and {@code GlobalExceptionHandler}.
 *
 * <p>Returns a mutable {@code LinkedHashMap} on purpose - callers that need
 * to add extra fields (e.g. {@code fieldErrors} for validation failures)
 * can just {@code .put(...)} onto the result instead of this class needing
 * to anticipate every extra field every handler might want.
 *
 * <p>Every error body is also COUNTED (ROADMAP 9.5, ADR-048):
 * {@code nexus.api.errors{status, code}} - 409 conflicts by code, login failures
 * ({@code invalid_credentials}), throttling... Codes are a stable, closed set
 * (ADR-010); anything not shaped like one is counted as {@code other}, so a bug
 * can never turn this into an unbounded label.
 */
public final class ProblemResponse {

    private static final Pattern CODE = Pattern.compile("^[a-z_]{1,40}$");

    private ProblemResponse() {
    }

    public static Map<String, Object> of(HttpStatus status, String error, String message) {
        Metrics.counter("nexus.api.errors", "status", Integer.toString(status.value()),
                "code", CODE.matcher(error == null ? "" : error).matches() ? error : "other").increment();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("status", status.value());
        body.put("error", error);
        body.put("message", message);
        return body;
    }
}
