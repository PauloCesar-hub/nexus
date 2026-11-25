package com.nexus.api.shared.security;

import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import tools.jackson.databind.ObjectMapper;

/** The one 429 body and header (ADR-023/036): {@code rate_limited}, {@code Retry-After} in whole seconds. */
public final class TooManyRequests {

    private TooManyRequests() {
    }

    /** Rounded UP, at least 1: "Retry-After: 0" invites an immediate retry storm. */
    public static String retryAfterSeconds(Duration retryAfter) {
        long millis = Math.max(retryAfter.toMillis(), 1);
        return Long.toString((millis + 999) / 1000);
    }

    public static void write(HttpServletResponse response, Duration retryAfter, ObjectMapper json) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, retryAfterSeconds(retryAfter));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getWriter(), ProblemResponse.of(HttpStatus.TOO_MANY_REQUESTS,
                "rate_limited", "Too many requests. Try again later."));
    }
}
