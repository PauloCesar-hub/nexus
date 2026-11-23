package com.nexus.api.shared.application.pagination;

import com.nexus.api.shared.domain.DomainValidationException;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * Keyset pagination helpers (ADR-012): page-size limits and the opaque cursor.
 *
 * <p>Cursor = base64url("v1|fingerprint|epochMicros|uuid"). The fingerprint is
 * a hash of the listing's sort + filters + scope: reusing a cursor with a
 * different sort or filter is rejected (400) instead of silently returning a
 * wrong page.
 *
 * <p>Not signed, deliberately: a forged cursor only moves the start position
 * inside a query that is already tenant-scoped, so it cannot reach other
 * tenants' rows. Microsecond precision matches Postgres {@code timestamptz}.
 */
public final class Pagination {

    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;

    private static final String VERSION = "v1";

    private Pagination() {
    }

    public static int limit(Integer requested) {
        if (requested == null) {
            return DEFAULT_LIMIT;
        }
        if (requested < 1 || requested > MAX_LIMIT) {
            throw new DomainValidationException("Limit must be between 1 and " + MAX_LIMIT + ".");
        }
        return requested;
    }

    /** Stable short hash of everything that defines the listing (scope, sort, filters). */
    public static String fingerprint(Object... listingDefinition) {
        StringBuilder canonical = new StringBuilder();
        for (Object part : listingDefinition) {
            canonical.append(part).append('\u001f');
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** @return null when no cursor was given (first page). */
    public static Keyset decode(String cursor, String expectedFingerprint) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|");
            if (parts.length != 4 || !VERSION.equals(parts[0]) || !expectedFingerprint.equals(parts[1])) {
                throw new InvalidCursorException();
            }
            long micros = Long.parseLong(parts[2]);
            Instant timestamp = Instant.ofEpochSecond(Math.floorDiv(micros, 1_000_000L),
                    Math.floorMod(micros, 1_000_000L) * 1_000L);
            return new Keyset(timestamp, UUID.fromString(parts[3]));
        } catch (IllegalArgumentException malformed) {   // bad base64, number or UUID
            throw new InvalidCursorException();
        }
    }

    public static String encode(Keyset keyset, String fingerprint) {
        long micros = Math.addExact(Math.multiplyExact(keyset.timestamp().getEpochSecond(), 1_000_000L),
                keyset.timestamp().getNano() / 1_000L);
        String raw = String.join("|", VERSION, fingerprint, Long.toString(micros), keyset.id().toString());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Builds the page from a fetch of {@code limit + 1} rows: the extra row only
     * tells whether another page exists (no count query needed).
     */
    public static <T> Slice<T> slice(List<T> fetchedLimitPlusOne, int limit, Function<T, Keyset> keyOf,
                                     String fingerprint) {
        if (fetchedLimitPlusOne.size() <= limit) {
            return new Slice<>(fetchedLimitPlusOne, null);
        }
        List<T> page = fetchedLimitPlusOne.subList(0, limit);
        return new Slice<>(page, encode(keyOf.apply(page.get(limit - 1)), fingerprint));
    }
}
