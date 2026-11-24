package com.nexus.api.shared.security;

import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code Idempotency-Key} for mutating requests (ROADMAP 5.3, ADR-028).
 *
 * <ul>
 *   <li>Applies to authenticated POST/PUT/PATCH/DELETE that carry the header.
 *       Never to public routes: replaying a login or refresh response would
 *       hand its tokens to whoever repeats the call.</li>
 *   <li>Keys are per USER: the same key from two users is two keys.</li>
 *   <li>First request: the key is reserved IN_PROGRESS, the request runs, the
 *       response (status, content type, body) is stored for 24 h - unless it
 *       is a 5xx, in which case the key is released so the client can retry.</li>
 *   <li>Same key, same request: the stored response is replayed with
 *       {@code Idempotent-Replayed: true}; nothing runs again.</li>
 *   <li>Same key, different request: 422 {@code idempotency_key_reused}.</li>
 *   <li>Same key while the first is still running: 409
 *       {@code idempotency_request_in_progress}. A reservation older than
 *       5 minutes is abandoned (crashed process) and may run again.</li>
 * </ul>
 * Runs right after {@link JwtAuthenticationFilter} (it needs the principal).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class IdempotencyKeyFilter extends OncePerRequestFilter {

    public static final String HEADER = "Idempotency-Key";
    public static final String REPLAYED = "Idempotent-Replayed";

    private static final Set<String> MUTATING = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final Pattern KEY = Pattern.compile("^[\\x21-\\x7E]{1,255}$");
    private static final Duration TTL = Duration.ofHours(24);
    private static final Duration ABANDONED = Duration.ofMinutes(5);
    private static final int MAX_STORED_BODY = 1_000_000;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public IdempotencyKeyFilter(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return request.getHeader(HEADER) == null || !MUTATING.contains(request.getMethod())
                || PublicEndpoints.isPublic(request.getMethod(), path) || CurrentPrincipalHolder.get().isEmpty();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String key = request.getHeader(HEADER);
        if (!KEY.matcher(key).matches()) {
            problem(response, HttpStatus.BAD_REQUEST, "invalid_idempotency_key",
                    "Idempotency-Key must be 1-255 visible ASCII characters.");
            return;
        }
        UUID user = CurrentPrincipalHolder.require().userId();
        byte[] body = request.getInputStream().readAllBytes();
        String hash = hash(request, body);

        if (!reserve(user, key, hash)) {
            replayOrRefuse(user, key, hash, response);
            return;
        }
        ContentCachingResponseWrapper captured = new ContentCachingResponseWrapper(response);
        boolean completed = false;
        try {
            chain.doFilter(new CachedBodyRequest(request, body), captured);
            if (captured.getStatus() < 500 && captured.getContentSize() <= MAX_STORED_BODY) {
                jdbc.update("UPDATE idempotency_keys SET state = 'COMPLETED', response_status = ?, response_type = ?, "
                                + "response_body = ? WHERE user_id = ? AND idempotency_key = ?",
                        captured.getStatus(), captured.getContentType(), captured.getContentAsByteArray(), user, key);
                completed = true;
            }
        } finally {
            if (!completed) {
                // 5xx, exception or oversized: release the key so a retry runs for real.
                jdbc.update("DELETE FROM idempotency_keys WHERE user_id = ? AND idempotency_key = ? "
                        + "AND state = 'IN_PROGRESS'", user, key);
            }
            captured.copyBodyToResponse();
        }
    }

    /** Expired keys are reclaimed lazily by {@link #reserve}; this keeps the table bounded. */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelayString = "1h", initialDelayString = "5m")
    public void purgeExpired() {
        jdbc.update("DELETE FROM idempotency_keys WHERE expires_at < now()");
    }

    /** True if this request now owns the key (new, expired, or abandoned in progress). */
    private boolean reserve(UUID user, String key, String hash) {
        int taken = jdbc.update("""
                INSERT INTO idempotency_keys (user_id, idempotency_key, request_hash, state, expires_at)
                VALUES (?, ?, ?, 'IN_PROGRESS', now() + make_interval(secs => ?))
                ON CONFLICT (user_id, idempotency_key) DO UPDATE
                    SET request_hash = EXCLUDED.request_hash, state = 'IN_PROGRESS', response_status = NULL,
                        response_type = NULL, response_body = NULL, created_at = now(), expires_at = EXCLUDED.expires_at
                    WHERE idempotency_keys.expires_at < now()
                       OR (idempotency_keys.state = 'IN_PROGRESS'
                           AND idempotency_keys.created_at < now() - make_interval(secs => ?))
                """, user, key, hash, TTL.toSeconds(), ABANDONED.toSeconds());
        return taken == 1;
    }

    private void replayOrRefuse(UUID user, String key, String hash, HttpServletResponse response) throws IOException {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT request_hash, state, response_status, response_type, "
                + "response_body FROM idempotency_keys WHERE user_id = ? AND idempotency_key = ?", user, key);
        if (rows.isEmpty()) {   // released between our insert and this read (a 5xx): ask for a retry
            problem(response, HttpStatus.CONFLICT, "idempotency_request_in_progress",
                    "A request with this Idempotency-Key is being processed. Retry shortly.");
            return;
        }
        Map<String, Object> row = rows.get(0);
        if (!hash.equals(row.get("request_hash"))) {
            problem(response, HttpStatus.UNPROCESSABLE_CONTENT, "idempotency_key_reused",
                    "This Idempotency-Key was used for a different request.");
            return;
        }
        if (!"COMPLETED".equals(row.get("state"))) {
            response.setHeader("Retry-After", "1");
            problem(response, HttpStatus.CONFLICT, "idempotency_request_in_progress",
                    "A request with this Idempotency-Key is being processed. Retry shortly.");
            return;
        }
        response.setStatus((Integer) row.get("response_status"));
        response.setHeader(REPLAYED, "true");
        if (row.get("response_type") != null) {
            response.setContentType((String) row.get("response_type"));
        }
        byte[] stored = (byte[]) row.get("response_body");
        if (stored != null && stored.length > 0) {
            response.getOutputStream().write(stored);
        }
    }

    private void problem(HttpServletResponse response, HttpStatus status, String error, String message)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), ProblemResponse.of(status, error, message));
    }

    private static String hash(HttpServletRequest request, byte[] body) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update((request.getMethod() + " " + request.getRequestURI() + "?"
                    + (request.getQueryString() == null ? "" : request.getQueryString()) + "\n")
                    .getBytes(StandardCharsets.UTF_8));
            digest.update(body);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** The body was read to hash it; controllers read it again from here. */
    private static final class CachedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return in.read(b, off, len);
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
