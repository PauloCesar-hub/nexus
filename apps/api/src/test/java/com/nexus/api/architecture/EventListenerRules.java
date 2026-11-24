package com.nexus.api.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * ROADMAP 1.7 / ADR-008. Domain events are published INSIDE the business
 * transaction (until the Phase 5 outbox). A plain {@code @EventListener} runs
 * synchronously in that transaction: if it throws, the user's registration /
 * issue creation is rolled back because of a side effect.
 *
 * <p>Already enforced by Spring itself at startup, so not repeated here: a
 * transactional listener that is also {@code @Transactional} must use
 * {@code REQUIRES_NEW} or {@code NOT_SUPPORTED}.
 *
 * <p>NOT enforceable statically (documented in ADR-008): an AFTER_COMMIT
 * listener calling another {@code @Transactional(REQUIRED)} service joins the
 * already-committed transaction and its writes are silently lost.
 */
final class EventListenerRules {

    private EventListenerRules() {
    }

    /** Domain events must be consumed by @TransactionalEventListener, never a plain @EventListener. */
    static final ArchRule NO_PLAIN_LISTENER_FOR_DOMAIN_EVENTS = methods()
            .that().areAnnotatedWith(EventListener.class)
            .should(notConsumeDomainEvents())
            .allowEmptyShould(true)
            .because("a plain @EventListener runs inside the publisher's transaction - its failure "
                    + "rolls back the business write (ROADMAP 1.7, ADR-008)");

    /** And only after the business transaction committed. */
    static final ArchRule TRANSACTIONAL_LISTENERS_RUN_AFTER_COMMIT = methods()
            .that().areAnnotatedWith(TransactionalEventListener.class)
            .should(runAfterCommit())
            .allowEmptyShould(true)
            .because("BEFORE_COMMIT listeners can still roll back the business write; AFTER_ROLLBACK/"
                    + "AFTER_COMPLETION react to work that did not happen (ADR-008)");

    private static ArchCondition<JavaMethod> notConsumeDomainEvents() {
        return new ArchCondition<>("not take a domain event parameter") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                for (JavaClass parameter : method.getRawParameterTypes()) {
                    if (isDomainEvent(parameter)) {
                        events.add(SimpleConditionEvent.violated(method,
                                method.getFullName() + " consumes domain event " + parameter.getSimpleName()
                                        + " with a plain @EventListener; use @TransactionalEventListener"));
                    }
                }
                EventListener annotation = method.getAnnotationOfType(EventListener.class);
                for (Class<?> declared : annotation.classes()) {
                    String pkg = declared.getPackageName();
                    if (pkg.contains(".domain.event") || pkg.contains(".application.event")) {
                        events.add(SimpleConditionEvent.violated(method,
                                method.getFullName() + " listens to domain event " + declared.getSimpleName()
                                        + " via @EventListener(classes=...); use @TransactionalEventListener"));
                    }
                }
            }
        };
    }

    private static ArchCondition<JavaMethod> runAfterCommit() {
        return new ArchCondition<>("use phase AFTER_COMMIT") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                TransactionPhase phase = method.getAnnotationOfType(TransactionalEventListener.class).phase();
                if (phase == TransactionPhase.BEFORE_COMMIT && isSanctionedBeforeCommit(method)) {
                    return;   // ADR-024/025: must commit WITH the action, or not at all
                }
                if (phase != TransactionPhase.AFTER_COMMIT) {
                    events.add(SimpleConditionEvent.violated(method,
                            method.getFullName() + " uses phase " + phase + "; must be AFTER_COMMIT"));
                }
            }
        };
    }

    /**
     * The TWO exceptions: the audit recorder (ADR-024) and the outbox writer
     * (ADR-025) write in the business transaction on purpose - the record must
     * exist if and only if the change committed - and keep one connection.
     */
    private static boolean isSanctionedBeforeCommit(JavaMethod method) {
        String pkg = method.getOwner().getPackageName();
        return pkg.contains(".audit.application.")                    // ADR-024: audit record
                || pkg.endsWith(".shared.infrastructure.outbox");     // ADR-025: outbox row
    }

    /** Domain events and cross-context integration events (ADR-014) alike. */
    private static boolean isDomainEvent(JavaClass type) {
        return type.getPackageName().contains(".domain.event") || type.getPackageName().contains(".application.event");
    }
}
