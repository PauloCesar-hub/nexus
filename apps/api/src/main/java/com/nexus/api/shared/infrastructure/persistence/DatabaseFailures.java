package com.nexus.api.shared.infrastructure.persistence;

import java.sql.SQLException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * "The database cannot serve this right now": a transient infrastructure failure, answered 503
 * {@code database_unavailable}, never 500 (ROADMAP 13.4, ADR-066).
 *
 * <p>Spring's JDBC translation already calls most of these a {@link DataAccessResourceFailureException}.
 * Hibernate does not. A full disk (SQLSTATE 53100) reached the client as a
 * {@code JpaSystemException}, a 500 with a stack trace (chaos finding F4). So the SQLSTATE in the
 * cause chain decides as well:
 * <ul>
 *   <li>{@code 08} connection exception;</li>
 *   <li>{@code 53} insufficient resources (disk full, out of memory, too many connections);</li>
 *   <li>{@code 57P} operator intervention (shutdown, crash shutdown, cannot connect now);</li>
 *   <li>{@code 58} system error (I/O error).</li>
 * </ul>
 */
public final class DatabaseFailures {

    private static final int MAX_DEPTH = 16;

    private DatabaseFailures() {
    }

    public static boolean isUnavailable(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < MAX_DEPTH; depth++, current = current.getCause()) {
            if (current instanceof DataAccessResourceFailureException || current instanceof CannotCreateTransactionException) {
                return true;
            }
            if (current instanceof SQLException sql && unavailableState(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    static boolean unavailableState(String state) {
        return state != null && (state.startsWith("08") || state.startsWith("53") || state.startsWith("57P")
                || state.startsWith("58"));
    }
}
