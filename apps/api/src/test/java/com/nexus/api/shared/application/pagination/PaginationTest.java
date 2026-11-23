package com.nexus.api.shared.application.pagination;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.shared.domain.DomainValidationException;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PaginationTest {

    private static final String FP = Pagination.fingerprint("issues", "p1", "CREATED_AT_DESC");

    @Test
    void cursorRoundTripsAtMicrosecondPrecision() {
        Keyset keyset = new Keyset(Instant.parse("2026-11-23T10:15:30.123456Z"), UUID.randomUUID());
        assertThat(Pagination.decode(Pagination.encode(keyset, FP), FP)).isEqualTo(keyset);
    }

    @Test
    void cursorBeforeTheEpochAlsoRoundTrips() {
        Keyset keyset = new Keyset(Instant.parse("1969-12-31T23:59:59.999999Z"), UUID.randomUUID());
        assertThat(Pagination.decode(Pagination.encode(keyset, FP), FP)).isEqualTo(keyset);
    }

    @Test
    void cursorFromAnotherSortOrFilterIsRejected() {
        String cursor = Pagination.encode(new Keyset(Instant.now(), UUID.randomUUID()), FP);
        String otherSort = Pagination.fingerprint("issues", "p1", "CREATED_AT_ASC");
        assertThatThrownBy(() -> Pagination.decode(cursor, otherSort)).isInstanceOf(InvalidCursorException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"!!!not-base64!!!", "aGVsbG8", "djF8YWJjfDEyM3xub3QtYS11dWlk"})
    void garbageCursorsAreRejected(String cursor) {
        assertThatThrownBy(() -> Pagination.decode(cursor, FP)).isInstanceOf(InvalidCursorException.class);
    }

    @Test
    void forgedButWellFormedCursorIsAcceptedBecauseItOnlyMovesWithinTheTenantScopedQuery() {
        String forged = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("v1|" + FP + "|0|" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8));
        assertThat(Pagination.decode(forged, FP)).isNotNull();
    }

    @Test
    void noCursorMeansFirstPage() {
        assertThat(Pagination.decode(null, FP)).isNull();
        assertThat(Pagination.decode(" ", FP)).isNull();
    }

    @Test
    void limitDefaultsAndBounds() {
        assertThat(Pagination.limit(null)).isEqualTo(20);
        assertThat(Pagination.limit(100)).isEqualTo(100);
        assertThatThrownBy(() -> Pagination.limit(0)).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Pagination.limit(101)).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void sliceUsesTheExtraRowOnlyToKnowThereIsAnotherPage() {
        record Row(Instant at, UUID id) { }
        List<Row> fetched = List.of(new Row(Instant.now(), UUID.randomUUID()), new Row(Instant.now(), UUID.randomUUID()),
                new Row(Instant.now(), UUID.randomUUID()));

        Slice<Row> page = Pagination.slice(fetched, 2, r -> new Keyset(r.at(), r.id()), FP);
        assertThat(page.items()).hasSize(2);
        assertThat(Pagination.decode(page.nextCursor(), FP).id()).isEqualTo(fetched.get(1).id());

        Slice<Row> last = Pagination.slice(fetched.subList(0, 2), 2, r -> new Keyset(r.at(), r.id()), FP);
        assertThat(last.nextCursor()).isNull();
    }
}
