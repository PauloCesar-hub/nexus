package com.nexus.api.incident.domain.model;

import static com.nexus.api.incident.domain.model.IncidentStatus.ACKNOWLEDGED;
import static com.nexus.api.incident.domain.model.IncidentStatus.INVESTIGATING;
import static com.nexus.api.incident.domain.model.IncidentStatus.MITIGATED;
import static com.nexus.api.incident.domain.model.IncidentStatus.OPEN;
import static com.nexus.api.incident.domain.model.IncidentStatus.RESOLVED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.shared.domain.DomainValidationException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** ADR-040: the workflow, the comparison and the input rules, pinned. */
class IncidentDomainTest {

    @Test
    void theWorkflow() {
        assertThat(IncidentTransitions.allowedFrom(OPEN)).containsExactlyInAnyOrder(ACKNOWLEDGED, RESOLVED);
        assertThat(IncidentTransitions.allowedFrom(ACKNOWLEDGED))
                .containsExactlyInAnyOrder(INVESTIGATING, MITIGATED, RESOLVED);
        assertThat(IncidentTransitions.allowedFrom(INVESTIGATING)).containsExactlyInAnyOrder(MITIGATED, RESOLVED);
        assertThat(IncidentTransitions.allowedFrom(MITIGATED)).containsExactlyInAnyOrder(INVESTIGATING, RESOLVED);
        assertThat(IncidentTransitions.allowedFrom(RESOLVED)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"OPEN,INVESTIGATING", "OPEN,MITIGATED", "OPEN,OPEN", "RESOLVED,OPEN", "RESOLVED,INVESTIGATING",
            "INVESTIGATING,ACKNOWLEDGED", "MITIGATED,ACKNOWLEDGED", "ACKNOWLEDGED,OPEN"})
    void illegalMovesNameTheLegalOnes(IncidentStatus from, IncidentStatus to) {
        assertThatThrownBy(() -> IncidentTransitions.check(from, to))
                .isInstanceOfSatisfying(InvalidIncidentTransitionException.class, ex -> {
                    assertThat(ex.current()).isEqualTo(from);
                    assertThat(ex.allowed()).isEqualTo(IncidentTransitions.allowedFrom(from).stream().map(Enum::name)
                            .sorted().toList());
                });
    }

    @Test
    void allowedFromIsACopy() {
        IncidentTransitions.allowedFrom(OPEN).add(MITIGATED);
        assertThat(IncidentTransitions.allowedFrom(OPEN)).doesNotContain(MITIGATED);
    }

    @ParameterizedTest
    @CsvSource({"GT,5.000001,true", "GT,5,false", "GTE,5,true", "GTE,4.999999,false", "LT,4.999999,true",
            "LT,5,false", "LTE,5,true", "LTE,5.000001,false"})
    void comparatorsAreExactDecimals(AlertComparator comparator, String value, boolean breaches) {
        assertThat(comparator.breaches(new BigDecimal(value), new BigDecimal("5.000000"))).isEqualTo(breaches);
    }

    @Test
    void environmentScopedRulesIgnoreOtherEnvironmentsAndDisabledRulesNeverFire() {
        UUID prod = UUID.randomUUID();
        AlertRule anywhere = rule(null);
        AlertRule prodOnly = rule(prod);
        BigDecimal bad = new BigDecimal("7");
        assertThat(anywhere.breachedBy(null, bad)).isTrue();
        assertThat(anywhere.breachedBy(UUID.randomUUID(), bad)).isTrue();
        assertThat(prodOnly.breachedBy(prod, bad)).isTrue();
        assertThat(prodOnly.breachedBy(UUID.randomUUID(), bad)).isFalse();
        assertThat(prodOnly.breachedBy(null, bad)).as("a sample without environment").isFalse();
        assertThat(anywhere.breachedBy(null, new BigDecimal("5"))).isFalse();
        assertThat(anywhere.disable(Instant.now())).isTrue();
        assertThat(anywhere.disable(Instant.now())).isFalse();
        assertThat(anywhere.breachedBy(null, bad)).isFalse();
    }

    @Test
    void metricsAreNormalizedIdentifiers() {
        assertThat(AlertRule.validMetric("  HTTP.Error_Rate ")).isEqualTo("http.error_rate");
        assertThat(AlertRule.validMetric("I")).as("Locale.ROOT").isEqualTo("i");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "1rate", "_rate", "error rate", "error-rate", "taxa_de_erro_é"})
    void rejectsMetrics(String metric) {
        assertThatThrownBy(() -> AlertRule.validMetric(metric)).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void valuesFitTheColumn() {
        assertThat(AlertRule.validValue(new BigDecimal("1.23456789"))).isEqualByComparingTo("1.234568");
        assertThat(AlertRule.validValue(new BigDecimal("99999999999999.999999"))).isNotNull();
        assertThatThrownBy(() -> AlertRule.validValue(new BigDecimal("100000000000000")))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> AlertRule.validValue(null)).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void incidentsAreOpenWithAKeyAndADefaultSeverity() {
        Incident manual = Incident.manual(UUID.randomUUID(), UUID.randomUUID(), null, 42, "  DB down ", null,
                UUID.randomUUID(), Instant.now());
        assertThat(manual.key()).isEqualTo("INCIDENT-42");
        assertThat(manual.title()).isEqualTo("DB down");
        assertThat(manual.status()).isEqualTo(OPEN);
        assertThat(manual.severity()).isEqualTo(IncidentSeverity.SEV3);
        assertThat(manual.source()).isEqualTo(IncidentSource.MANUAL);
        assertThatThrownBy(() -> Incident.manual(UUID.randomUUID(), UUID.randomUUID(), null, 1, " ", null,
                UUID.randomUUID(), Instant.now())).isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Incident.manual(UUID.randomUUID(), UUID.randomUUID(), null, 1, "x".repeat(201), null,
                UUID.randomUUID(), Instant.now())).isInstanceOf(DomainValidationException.class);

        AlertRule rule = rule(null);
        Incident automatic = Incident.fromRule(rule, null, 7, "error_rate GT 5", Instant.now());
        assertThat(automatic.source()).isEqualTo(IncidentSource.METRIC_RULE);
        assertThat(automatic.alertRuleId()).isEqualTo(rule.id());
        assertThat(automatic.openedBy()).isNull();
        assertThat(automatic.severity()).isEqualTo(IncidentSeverity.SEV2);
    }

    private static AlertRule rule(UUID environmentId) {
        return AlertRule.create(UUID.randomUUID(), UUID.randomUUID(), environmentId, "error_rate", AlertComparator.GT,
                new BigDecimal("5"), IncidentSeverity.SEV2, UUID.randomUUID(), Instant.now());
    }
}
