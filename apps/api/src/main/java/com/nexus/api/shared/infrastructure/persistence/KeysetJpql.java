package com.nexus.api.shared.infrastructure.persistence;

import com.nexus.api.shared.domain.pagination.Keyset;
import jakarta.persistence.TypedQuery;

/**
 * JPQL fragments for keyset pagination (ADR-012), shared by the adapters.
 *
 * <p>Uses a row-value comparison, {@code (ts, id) > (:ts, :id)}, which
 * Hibernate renders as a Postgres row comparison - the form the planner can
 * answer with a single seek into a (owner, ts, id) index.
 *
 * <p>Field names come from code (enum-driven), never from request input, and
 * all values are bound parameters: no injection surface.
 */
public final class KeysetJpql {

    private KeysetJpql() {
    }

    /** {@code ""} for the first page, else {@code " and (alias.ts, alias.id) </> (:ksTs, :ksId)"}. */
    public static String after(String alias, String timestampField, boolean descending, Keyset after) {
        if (after == null) {
            return "";
        }
        return " and (" + alias + "." + timestampField + ", " + alias + ".id) "
                + (descending ? "<" : ">") + " (:ksTs, :ksId)";
    }

    public static String orderBy(String alias, String timestampField, boolean descending) {
        String direction = descending ? " desc" : " asc";
        return " order by " + alias + "." + timestampField + direction + ", " + alias + ".id" + direction;
    }

    public static <T> TypedQuery<T> bind(TypedQuery<T> query, Keyset after, int fetchSize) {
        if (after != null) {
            query.setParameter("ksTs", after.timestamp());
            query.setParameter("ksId", after.id());
        }
        return query.setMaxResults(fetchSize);
    }
}
