package com.nexus.api.automation.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.shared.domain.DomainValidationException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** ADR-042: no loops by construction, and the typed conditions. */
class AutomationDomainTest {

    private static final Instant T0 = Instant.parse("2026-11-25T10:00:00Z");

    /**
     * Walks trigger -> allowed action -> triggers it causes -> ... from every trigger.
     * Reaching a trigger already on the current path is a loop: an automation could fire itself.
     */
    @Test
    void theTriggerActionGraphIsAcyclic() {
        for (AutomationTrigger start : AutomationTrigger.values()) {
            assertNoCycle(start, new ArrayDeque<>());
        }
    }

    private static void assertNoCycle(AutomationTrigger trigger, Deque<AutomationTrigger> path) {
        assertThat(path).as("loop: %s -> %s", path, trigger).doesNotContain(trigger);
        path.push(trigger);
        for (AutomationTrigger next : trigger.allowedAction().causes()) {
            assertNoCycle(next, path);
        }
        path.pop();
    }

    @Test
    void thePairsAndWhatTheyCause() {
        assertThat(AutomationTrigger.DEPLOYMENT_FINISHED.allowedAction()).isEqualTo(AutomationAction.OPEN_INCIDENT);
        assertThat(AutomationTrigger.INCIDENT_OPENED.allowedAction()).isEqualTo(AutomationAction.ADD_INCIDENT_NOTE);
        assertThat(AutomationAction.OPEN_INCIDENT.causes()).containsExactly(AutomationTrigger.INCIDENT_OPENED);
        assertThat(AutomationAction.ADD_INCIDENT_NOTE.causes()).isEmpty();
        assertThat(EnumSet.allOf(AutomationAction.class)).allSatisfy(a -> assertThat(a.causes()).isNotNull());
    }

    @Test
    void deploymentConditionsFilterByStatusAndEnvironment() {
        UUID prod = UUID.randomUUID();
        Automation failures = Automation.onDeploymentFinished(UUID.randomUUID(), UUID.randomUUID(), "f",
                Set.of(" failed ", "ROLLBACK_FAILED"), prod, "sev2", UUID.randomUUID(), T0);
        assertThat(failures.statuses()).containsExactlyInAnyOrder("FAILED", "ROLLBACK_FAILED");
        assertThat(failures.actionSeverity()).isEqualTo("SEV2");
        assertThat(failures.matchesDeployment("FAILED", prod)).isTrue();
        assertThat(failures.matchesDeployment("SUCCEEDED", prod)).isFalse();
        assertThat(failures.matchesDeployment("FAILED", UUID.randomUUID())).as("another environment").isFalse();

        Automation any = Automation.onDeploymentFinished(UUID.randomUUID(), UUID.randomUUID(), "a", null, null, "SEV4",
                UUID.randomUUID(), T0);
        assertThat(any.matchesDeployment("CANCELLED", UUID.randomUUID())).isTrue();
        assertThat(any.matchesIncident("SEV1")).as("wrong trigger").isFalse();
        any.disable(T0);
        assertThat(any.matchesDeployment("FAILED", null)).as("disabled").isFalse();
    }

    @Test
    void incidentConditionIsAMinimumSeverity() {
        Automation sev2OrWorse = Automation.onIncidentOpened(UUID.randomUUID(), UUID.randomUUID(), "runbook", "SEV2",
                "See https://runbooks/db", UUID.randomUUID(), T0);
        assertThat(sev2OrWorse.matchesIncident("SEV1")).isTrue();
        assertThat(sev2OrWorse.matchesIncident("SEV2")).isTrue();
        assertThat(sev2OrWorse.matchesIncident("SEV3")).isFalse();
        Automation every = Automation.onIncidentOpened(UUID.randomUUID(), UUID.randomUUID(), "all", null, "n",
                UUID.randomUUID(), T0);
        assertThat(every.matchesIncident("SEV4")).isTrue();
    }

    @Test
    void invalidDefinitions() {
        UUID org = UUID.randomUUID();
        UUID project = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        assertThatThrownBy(() -> Automation.onDeploymentFinished(org, project, "x", Set.of("DEPLOYING"), null, "SEV1",
                user, T0)).as("not a terminal status").isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Automation.onDeploymentFinished(org, project, "x", null, null, null, user, T0))
                .as("severity required").isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Automation.onDeploymentFinished(org, project, "x", null, null, "P1", user, T0))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Automation.onIncidentOpened(org, project, "x", null, " ", user, T0))
                .as("note required").isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Automation.onIncidentOpened(org, project, "x", null, "n".repeat(2001), user, T0))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Automation.onIncidentOpened(org, project, " ", null, "n", user, T0))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void enableAndDisableAreIdempotent() {
        Automation a = Automation.onIncidentOpened(UUID.randomUUID(), UUID.randomUUID(), "x", null, "n",
                UUID.randomUUID(), T0);
        assertThat(a.enable(T0)).isFalse();
        assertThat(a.disable(T0)).isTrue();
        assertThat(a.disable(T0)).isFalse();
        assertThat(a.enable(T0)).isTrue();
    }
}
