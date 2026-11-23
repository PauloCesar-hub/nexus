package com.nexus.api.shared.interfaces.rest;

import com.nexus.api.shared.application.pagination.Slice;
import java.util.List;
import java.util.function.Function;

/**
 * Wire format of every paginated listing (ADR-012):
 * {@code {"items": [...], "nextCursor": "..." | null}}. Pass {@code nextCursor}
 * back as {@code ?cursor=} with the SAME sort and filters to get the next page.
 */
public record PageResponse<T>(List<T> items, String nextCursor) {

    public static <S, T> PageResponse<T> from(Slice<S> slice, Function<S, T> mapper) {
        return new PageResponse<>(slice.items().stream().map(mapper).toList(), slice.nextCursor());
    }
}
