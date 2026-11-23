package com.nexus.api.shared.interfaces.rest;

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
 */
public final class ProblemResponse {

    private ProblemResponse() {
    }

    public static Map<String, Object> of(HttpStatus status, String error, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("status", status.value());
        body.put("error", error);
        body.put("message", message);
        return body;
    }
}
