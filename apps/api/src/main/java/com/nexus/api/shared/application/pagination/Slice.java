package com.nexus.api.shared.application.pagination;

import java.util.List;

/**
 * One page of a keyset-paginated listing (ADR-012). {@code nextCursor} is
 * null on the last page. No total count on purpose: count(*) on a large,
 * busy table costs more than the page itself.
 */
public record Slice<T>(List<T> items, String nextCursor) {

    public Slice {
        items = List.copyOf(items);
    }
}
