package com.nexus.api.shared.infrastructure.persistence;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Identifies WHICH unique constraint a failed write violated, so repository
 * adapters can translate exactly that case into a domain exception
 * (ROADMAP 1.3).
 *
 * <p>Why adapters must flush and translate: with JPA a new entity's INSERT
 * runs at flush, which for {@code @Transactional} services is the COMMIT -
 * after the service method returned. A try/catch in the service would never
 * see the violation; it would surface from the transaction proxy as a 500.
 *
 * <p>Why match by constraint name and SQLState {@code 23505}
 * (unique_violation) instead of catching every
 * {@link DataIntegrityViolationException}: a foreign-key, NOT NULL or CHECK
 * violation is a bug and must stay a loud 500, not be disguised as a 409.
 * Constraint names come from the Flyway migrations ({@code uq_*}); renaming
 * one there must be mirrored in the adapter (the adapter integration tests
 * fail if not).
 */
public final class UniqueConstraints {

    private static final String UNIQUE_VIOLATION = "23505";

    private UniqueConstraints() {
    }

    public static boolean isViolationOf(DataIntegrityViolationException ex, String constraintName) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof ConstraintViolationException violation) {
                return UNIQUE_VIOLATION.equals(violation.getSQLState())
                        && constraintName.equalsIgnoreCase(violation.getConstraintName());
            }
        }
        return false;
    }
}
