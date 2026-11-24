package com.nexus.api.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.audit.application.service.AuditRecorder;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * ADR-024 guard: every integration event (a state change some other context
 * may observe) is recorded in the audit trail. Adding an event without an
 * {@link AuditRecorder} mapping fails here, not in an incident review.
 */
class AuditCoverageArchitectureTest {

    private static Class<?> load(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void everyIntegrationEventHasAnAuditMapping() {
        Set<String> events = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.nexus.api").stream()
                .filter(c -> c.getPackageName().endsWith(".application.event"))
                .filter(JavaClass::isRecord)
                .map(JavaClass::getName)
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> mapped = Arrays.stream(AuditRecorder.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(TransactionalEventListener.class))
                .map(Method::getParameterTypes)
                .filter(p -> p.length == 1)
                .map(p -> p[0].getName())
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(events).as("integration events found").hasSizeGreaterThan(25);
        for (String event : events) {
            assertThat(com.nexus.api.shared.application.event.IntegrationEvent.class)
                    .as("%s must implement IntegrationEvent to reach the outbox (ADR-025)", event)
                    .isAssignableFrom(load(event));
        }
        assertThat(mapped).as("events with no audit mapping").containsAll(events);
    }
}
