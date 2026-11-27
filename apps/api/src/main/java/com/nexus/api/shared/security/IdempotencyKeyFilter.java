package com.nexus.api.shared.security;

import com.nexus.api.shared.infrastructure.persistence.DatabaseFailures;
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
import java.sql.Timestamp;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code Idempotency-Key} for mutating requests (ROADMAP 5.3, ADR-028).
 *
 * <ul>
 *   <li>Applies to authenticated POST/PUT/PATCH/DELETE that carry the header.
 *       Never to public routes: replaying a login or refresh response would
 *       hand its tokens to whoever repeats the call. Never to
 *       {@link LongRunningEndpoints} (ADR-050): their wait must not hold a connection.</li>
 *   <li>Keys are per USER: the same key from two users is two keys.</li>
 *   <li>First request: the key is reserved IN_PROGRESS inside the transaction.
 *       The request runs and the response (status, content type, body) is committed with the business
 *       writes and stored for 24 h. A 5xx rolls back and releases the key, and so
 *       does a 429 (ADR-036): it is transient - stored, it would answer every
 *       retry with the same key with "too many requests" for 24 h.</li>
 *   <li>Same key, same request: the stored response is replayed with
 *       {@code Idempotent-Replayed: true}; nothing runs again.</li>
 *   <li>Same key, different request: 422 {@code idempotency_key_reused}.</li>
 *   <li>Same key while the first is still running: 409
 *       {@code idempotency_request_in_progress}. PostgreSQL releases the lock
 *       and rolls back the reservation if the transaction is interrupted.</li>
 * </ul>
 * Runs right after {@link JwtAuthenticationFilter} (it needs the principal).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class IdempotencyKeyFilter extends OncePerRequestFilter {

    public static final String HEADER = "Idempotency-Key";
    public static final String REPLAYED = "Idempotent-Replayed";

    private static final Logger log = LoggerFactory.getLogger(IdempotencyKeyFilter.class);
    private static final int MAX_REQUEST_BODY = 1_000_000;

    private static final Set<String> MUTATING = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final Pattern KEY = Pattern.compile("^[\\x21-\\x7E]{1,255}$");
    private static final Duration TTL = Duration.ofHours(24);
    private static final Duration LEGACY_RESERVATION_LEASE = Duration.ofMinutes(5);
    private static final int MAX_STORED_BODY = 1_000_000;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactions;

    public IdempotencyKeyFilter(JdbcTemplate jdbc, ObjectMapper objectMapper, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.transactions = transactions;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return request.getHeader(HEADER) == null || !MUTATING.contains(request.getMethod())
                || PublicEndpoints.isPublic(request.getMethod(), path) || CurrentPrincipalHolder.get().isEmpty()
                || LongRunningEndpoints.isLongRunning(request.getMethod(), path);   // ADR-050: no tx around a model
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
        byte[] body = request.getInputStream().readNBytes(MAX_REQUEST_BODY + 1);
        if (body.length > MAX_REQUEST_BODY) {
            problem(response, HttpStatus.CONTENT_TOO_LARGE, "request_too_large", "Request body exceeds the supported size.");
            return;
        }
        String hash = hash(request, body);

        ContentCachingResponseWrapper captured = new ContentCachingResponseWrapper(response);
        RequestOutcome outcome;
        try {
            outcome = transactions.execute(status -> {
                if (!tryLockKey(user, key)) {
                    return RequestOutcome.LOOKUP;
                }
                Timestamp reservation = reserve(user, key, hash);
                if (reservation == null) {
                    return RequestOutcome.LOOKUP;
                }
                try {
                    chain.doFilter(new CachedBodyRequest(request, body), captured);
                } catch (IOException | ServletException failure) {
                    throw new IllegalStateException("Failed to run idempotent request", failure);
                }
                if (isTransient(captured)) {
                    status.setRollbackOnly();
                    return RequestOutcome.RESPONSE;
                }
                if (status.isRollbackOnly()) {
                    if (isClientError(captured)) {
                        status.setRollbackOnly();
                        return RequestOutcome.CLIENT_ERROR_ROLLBACK;
                    }
                    throw new IllegalStateException("Idempotent business transaction must roll back");
                }
                storeResponse(user, key, reservation, captured);
                return RequestOutcome.RESPONSE;
            });
            if (outcome == RequestOutcome.CLIENT_ERROR_ROLLBACK) {
                rememberClientError(user, key, hash, captured);
            }
        } catch (ResponseStorageException | DataAccessResourceFailureException | CannotCreateTransactionException failure) {
            fail(response, failure, HttpStatus.SERVICE_UNAVAILABLE);
            return;
        } catch (RuntimeException failure) {
            // Untranslated transient DB failures (a full disk via Hibernate) are 503 too (ADR-066).
            fail(response, failure, DatabaseFailures.isUnavailable(failure)
                    ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.INTERNAL_SERVER_ERROR);
            return;
        }
        if (outcome == RequestOutcome.LOOKUP) {
            try {
                replayOrRefuse(user, key, hash, response);
            } catch (DataAccessException unavailable) {
                fail(response, unavailable, HttpStatus.SERVICE_UNAVAILABLE);
            }
        } else {
            captured.copyBodyToResponse();
        }
    }

    private enum RequestOutcome {
        LOOKUP, RESPONSE, CLIENT_ERROR_ROLLBACK
    }

    private boolean tryLockKey(UUID user, String key) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT pg_try_advisory_xact_lock(hashtextextended(
                    'nexus:idempotency:' || CAST(? AS text) || ':' || ?, 0))
                """, Boolean.class, user, key));
    }

    private void rememberClientError(UUID user, String key, String hash, ContentCachingResponseWrapper captured) {
        // The business transaction rolled back. Another request may have won since then.
        transactions.executeWithoutResult(status -> {
            if (tryLockKey(user, key)) {
                Timestamp reservation = reserve(user, key, hash);
                if (reservation != null) {
                    storeResponse(user, key, reservation, captured);
                }
            }
        });
    }

    /** Never stored: the same request may succeed later. */
    private static boolean isTransient(HttpServletResponse response) {
        return response.getStatus() >= 500 || response.getStatus() == HttpStatus.TOO_MANY_REQUESTS.value();
    }

    private static boolean isClientError(HttpServletResponse response) {
        return response.getStatus() >= 400 && response.getStatus() < 500;
    }

    private void storeResponse(UUID user, String key, Timestamp reservation, ContentCachingResponseWrapper captured) {
        if (captured.getContentSize() > MAX_STORED_BODY) {
            throw new IllegalStateException("Idempotent response exceeds the storage limit");
        }
        try {
            jdbc.update("UPDATE idempotency_keys SET state = 'COMPLETED', response_status = ?, response_type = ?, "
                            + "response_body = ? WHERE user_id = ? AND idempotency_key = ? AND created_at = ?",
                    captured.getStatus(), captured.getContentType(), captured.getContentAsByteArray(),
                    user, key, reservation);
        } catch (DataAccessException failure) {
            throw new ResponseStorageException(failure);
        }
    }

    private void fail(HttpServletResponse response, RuntimeException failure, HttpStatus status) throws IOException {
        log.warn("Idempotent request transaction failed: {}", failure.getClass().getSimpleName());
        response.reset();
        String code = status == HttpStatus.SERVICE_UNAVAILABLE ? "idempotency_unavailable" : "internal_error";
        problem(response, status, code, "The request could not be completed. Retry with the same Idempotency-Key.");
    }

    private static final class ResponseStorageException extends RuntimeException {
        private ResponseStorageException(DataAccessException cause) {
            super(cause);
        }
    }

    /** Expired keys are reclaimed lazily by {@link #reserve}; this keeps the table bounded. */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelayString = "1h", initialDelayString = "5m")
    public void purgeExpired() {
        jdbc.update("DELETE FROM idempotency_keys WHERE expires_at < now()");
    }

    /**
     * Called under the transaction lock. Retain the lease only for IN_PROGRESS rows
     * committed by older versions, including old replicas during a rolling deploy.
     */
    private Timestamp reserve(UUID user, String key, String hash) {
        return jdbc.query("""
                INSERT INTO idempotency_keys (user_id, idempotency_key, request_hash, state, expires_at)
                SELECT ?, ?, ?, 'IN_PROGRESS', now() + make_interval(secs => ?)
                WHERE NOT EXISTS (
                    SELECT 1 FROM idempotency_keys
                    WHERE user_id = ? AND idempotency_key = ? AND expires_at >= now()
                      AND (state = 'COMPLETED' OR created_at >= now() - make_interval(secs => ?))
                )
                ON CONFLICT (user_id, idempotency_key) DO UPDATE
                    SET request_hash = EXCLUDED.request_hash, state = 'IN_PROGRESS', response_status = NULL,
                        response_type = NULL, response_body = NULL, created_at = now(), expires_at = EXCLUDED.expires_at
                    WHERE idempotency_keys.expires_at < now()
                       OR (idempotency_keys.state = 'IN_PROGRESS'
                           AND idempotency_keys.created_at < now() - make_interval(secs => ?))
                RETURNING created_at
                """, (rs, row) -> rs.getTimestamp(1), user, key, hash, TTL.toSeconds(),
                user, key, LEGACY_RESERVATION_LEASE.toSeconds(), LEGACY_RESERVATION_LEASE.toSeconds()).stream().findFirst().orElse(null);
    }

    private void replayOrRefuse(UUID user, String key, String hash, HttpServletResponse response) throws IOException {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT request_hash, state, response_status, response_type, "
                + "response_body FROM idempotency_keys WHERE user_id = ? AND idempotency_key = ?", user, key);
        if (rows.isEmpty()) {
            inProgress(response);
            return;
        }
        Map<String, Object> row = rows.get(0);
        if (!hash.equals(row.get("request_hash"))) {
            problem(response, HttpStatus.UNPROCESSABLE_CONTENT, "idempotency_key_reused",
                    "This Idempotency-Key was used for a different request.");
            return;
        }
        if (!"COMPLETED".equals(row.get("state"))) {
            inProgress(response);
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

    private void inProgress(HttpServletResponse response) throws IOException {
        response.setHeader("Retry-After", "1");
        problem(response, HttpStatus.CONFLICT, "idempotency_request_in_progress",
                "A request with this Idempotency-Key is being processed. Retry shortly.");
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
