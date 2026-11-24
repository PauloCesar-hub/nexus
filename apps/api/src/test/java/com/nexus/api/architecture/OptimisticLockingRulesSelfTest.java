package com.nexus.api.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.architecture.fixtures.MutableAggregate;
import com.nexus.api.architecture.fixtures.UnsafeUpdates;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.EvaluationResult;
import org.junit.jupiter.api.Test;

/** Proves the ADR-002 guard fires on wrong code (production passes it today). */
class OptimisticLockingRulesSelfTest {

    @Test
    void mutatorOnTheAggregateIsCaughtButStaticFactoryIsNot() {
        String report = report(OptimisticLockingRules.noPublicStateMutatorsOn(MutableAggregate.class.getName()),
                MutableAggregate.class);
        assertThat(report).contains("rename(").doesNotContain("create(");
    }

    @Test
    void updatesWithoutVersionCheckOrWithoutBumpAreCaughtAndTheSafeOneIsNot() {
        String report = report(OptimisticLockingRules.modifyingQueriesAreVersionConditionedIn(UnsafeUpdates.class.getName()),
                UnsafeUpdates.class);
        assertThat(report).contains("renameWithoutVersionCheck(", "checksButDoesNotBump(", "systemUnassignWithoutBump(")
                .doesNotContain(".safe(").doesNotContain("systemUnassignSafe(");
    }

    private static String report(com.tngtech.archunit.lang.ArchRule rule, Class<?> fixture) {
        EvaluationResult result = rule.evaluate(new ClassFileImporter().importClasses(fixture));
        assertThat(result.hasViolation()).isTrue();
        return String.join("\n", result.getFailureReport().getDetails());
    }
}
