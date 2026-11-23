package com.nexus.api.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/** ROADMAP 1.7: enforce ADR-008 on all production code. Pure unit test (no Spring). */
class EventListenerArchitectureTest {

    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.nexus.api");

    @Test
    void domainEventsAreNeverConsumedByPlainListeners() {
        EventListenerRules.NO_PLAIN_LISTENER_FOR_DOMAIN_EVENTS.check(PRODUCTION);
    }

    @Test
    void transactionalListenersRunAfterCommit() {
        EventListenerRules.TRANSACTIONAL_LISTENERS_RUN_AFTER_COMMIT.check(PRODUCTION);
    }
}
