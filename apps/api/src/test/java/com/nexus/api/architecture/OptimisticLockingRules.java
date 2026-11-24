package com.nexus.api.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;

import com.nexus.api.shared.infrastructure.persistence.SystemBulkUpdate;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaFieldAccess;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/**
 * ROADMAP 1.12 / ADR-002. Issue edits are made concurrently by many users, so
 * every mutation must be a version-conditioned UPDATE. The realistic way to
 * break that is load-modify-save ({@code issue.rename(x); repository.save(issue)}):
 * JPA's {@code @Version} only protects inside one persistence context, not
 * across two HTTP requests (ADR-002, "Context").
 */
final class OptimisticLockingRules {

    private OptimisticLockingRules() {
    }

    /** R-A: the aggregate exposes no public method that writes its own state. */
    static ArchRule noPublicStateMutatorsOn(String aggregateClassName) {
        return methods()
                .that().areDeclaredIn(aggregateClassName)
                .and().arePublic()
                .and().doNotHaveModifier(JavaModifier.STATIC)
                .should(notWriteFields())
                .because("state changes must go through a version-conditioned repository UPDATE, not "
                        + "load-modify-save (ROADMAP 1.12, ADR-002)");
    }

    /** R-B: every bulk UPDATE checks and bumps the version. */
    static ArchRule modifyingQueriesAreVersionConditionedIn(String repositoryClassName) {
        return methods()
                .that().areDeclaredIn(repositoryClassName)
                .and().areAnnotatedWith(Modifying.class)
                .should(checkAndBumpVersion())
                .allowEmptyShould(true)
                .because("an UPDATE without 'version = :expectedVersion' silently overwrites concurrent edits "
                        + "(ADR-002)");
    }

    private static ArchCondition<JavaMethod> notWriteFields() {
        return new ArchCondition<>("not write any field") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                for (JavaFieldAccess access : method.getFieldAccesses()) {
                    if (access.getAccessType() == JavaFieldAccess.AccessType.SET) {
                        events.add(SimpleConditionEvent.violated(method, method.getFullName()
                                + " writes field " + access.getTarget().getName() + " " + location(access)));
                    }
                }
            }
        };
    }

    private static ArchCondition<JavaMethod> checkAndBumpVersion() {
        return new ArchCondition<>("contain 'version = :expectedVersion' and 'version = <alias>.version + 1'") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                Query query = method.isAnnotatedWith(Query.class) ? method.getAnnotationOfType(Query.class) : null;
                String jpql = query == null ? "" : query.value().replaceAll("\\s+", " ");
                boolean checks = jpql.matches("(?i).*\\b\\w+\\.version = :expectedVersion\\b.*");
                boolean bumps = jpql.matches("(?i).*\\b(\\w+)\\.version = \\1\\.version \\+ 1\\b.*");
                // A system-initiated bulk update has no client version to check, but must
                // still bump it so concurrent client edits conflict (ADR-015).
                boolean systemUpdate = method.isAnnotatedWith(SystemBulkUpdate.class);
                if (!bumps) {
                    events.add(SimpleConditionEvent.violated(method, method.getFullName()
                            + " is @Modifying but does not increment the version: " + jpql));
                } else if (!checks && !systemUpdate) {
                    events.add(SimpleConditionEvent.violated(method, method.getFullName()
                            + " is @Modifying but does not check 'version = :expectedVersion' (and is not a "
                            + "@SystemBulkUpdate): " + jpql));
                }
            }
        };
    }

    private static String location(JavaAccess<?> access) {
        return "(" + access.getSourceCodeLocation() + ")";
    }
}
