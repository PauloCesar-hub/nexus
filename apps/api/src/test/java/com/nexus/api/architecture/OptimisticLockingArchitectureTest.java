package com.nexus.api.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/** ROADMAP 1.12: enforce ADR-002 on the Issue aggregate. Pure unit test. */
class OptimisticLockingArchitectureTest {

    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.nexus.api");

    @Test
    void issueHasNoLoadModifySaveMutators() {
        OptimisticLockingRules.noPublicStateMutatorsOn("com.nexus.api.issue.domain.model.Issue").check(PRODUCTION);
    }

    @Test
    void everyIssueBulkUpdateIsVersionConditioned() {
        OptimisticLockingRules
                .modifyingQueriesAreVersionConditionedIn(
                        "com.nexus.api.issue.infrastructure.persistence.IssueJpaRepository")
                .check(PRODUCTION);
    }
}
