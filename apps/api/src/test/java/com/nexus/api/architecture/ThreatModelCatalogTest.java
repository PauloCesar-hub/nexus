package com.nexus.api.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * ROADMAP 14.3: {@code docs/security/threat-model.md} (STRIDE for the tenancy model) names the
 * test behind every control. This keeps those names real ({@link SecurityCatalogue}).
 */
class ThreatModelCatalogTest {

    private static final String FILE = "threat-model.md";
    private static final String SWEEP = "shared.TenantRouteSweepIntegrationTest";

    @Test
    void everyReferenceIsAnExistingTestMethod() throws Exception {
        SecurityCatalogue model = new SecurityCatalogue(FILE);
        assertThat(model.references()).as("references in the threat model").hasSizeGreaterThan(50);
        assertThat(model.broken()).as("threat model references that are not test methods").isEmpty();
    }

    @Test
    void everyAttackOfTheRouteSweepIsInTheThreatModel() throws Exception {
        assertThat(new SecurityCatalogue(FILE).citedFrom(SWEEP))
                .containsExactlyInAnyOrderElementsOf(SecurityCatalogue.testsOf(SWEEP));
    }
}
