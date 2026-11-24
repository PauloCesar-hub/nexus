package com.nexus.api.shared.infrastructure.persistence;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a {@code @Modifying} query that the SYSTEM runs (no client holds an
 * expected version), e.g. unassigning a user from all issues of a project
 * they can no longer see. The optimistic-locking rule (ADR-002,
 * {@code OptimisticLockingArchitectureTest}) then still requires the version
 * to be INCREMENTED - so a client editing concurrently gets a conflict
 * instead of overwriting - but not the {@code version = :expectedVersion}
 * check. The reason is mandatory and shows up in code review.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface SystemBulkUpdate {

    String reason();
}
