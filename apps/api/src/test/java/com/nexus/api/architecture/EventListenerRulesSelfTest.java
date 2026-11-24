package com.nexus.api.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.architecture.fixtures.BeforeCommitListenerViolation;
import com.nexus.api.architecture.fixtures.ClassesAttributeListenerViolation;
import com.nexus.api.architecture.fixtures.CompliantListener;
import com.nexus.api.architecture.fixtures.PlainListenerViolation;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.EvaluationResult;
import org.junit.jupiter.api.Test;

/**
 * Tests the guard itself: production has no listeners yet, so the production
 * check passes vacuously. This proves the rules DO fire on wrong code.
 */
class EventListenerRulesSelfTest {

    @Test
    void plainListenerForADomainEventIsCaught() {
        assertThat(violations(EventListenerRules.NO_PLAIN_LISTENER_FOR_DOMAIN_EVENTS, PlainListenerViolation.class))
                .contains("PlainListenerViolation.on(", "FixtureEvent");
    }

    @Test
    void domainEventDeclaredViaClassesAttributeIsCaught() {
        assertThat(violations(EventListenerRules.NO_PLAIN_LISTENER_FOR_DOMAIN_EVENTS,
                ClassesAttributeListenerViolation.class)).contains("classes=");
    }

    @Test
    void beforeCommitPhaseIsCaught() {
        assertThat(violations(EventListenerRules.TRANSACTIONAL_LISTENERS_RUN_AFTER_COMMIT,
                BeforeCommitListenerViolation.class)).contains("BEFORE_COMMIT");
    }

    @Test
    void beforeCommitIsAllowedOnlyForTheAuditTrail() {
        var classes = new ClassFileImporter().importClasses(
                com.nexus.api.architecture.fixtures.audit.application.service.AuditTrailFixture.class);
        assertThat(EventListenerRules.TRANSACTIONAL_LISTENERS_RUN_AFTER_COMMIT.evaluate(classes).hasViolation()).isFalse();
    }

    @Test
    void compliantListenerPassesBothRules() {
        var classes = new ClassFileImporter().importClasses(CompliantListener.class);
        assertThat(EventListenerRules.NO_PLAIN_LISTENER_FOR_DOMAIN_EVENTS.evaluate(classes).hasViolation()).isFalse();
        assertThat(EventListenerRules.TRANSACTIONAL_LISTENERS_RUN_AFTER_COMMIT.evaluate(classes).hasViolation()).isFalse();
    }

    private static String violations(com.tngtech.archunit.lang.ArchRule rule, Class<?> fixture) {
        EvaluationResult result = rule.evaluate(new ClassFileImporter().importClasses(fixture));
        assertThat(result.hasViolation()).as("rule must flag %s", fixture.getSimpleName()).isTrue();
        return String.join("\n", result.getFailureReport().getDetails());
    }
}
