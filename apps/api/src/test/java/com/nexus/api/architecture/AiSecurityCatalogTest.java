package com.nexus.api.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * ROADMAP 10.4: {@code docs/security/ai-security-tests.md} maps every AI threat to the test
 * that proves its control. This keeps it honest in both directions ({@link SecurityCatalogue}).
 */
class AiSecurityCatalogTest {

    private static final String FILE = "ai-security-tests.md";
    private static final String SUITE = "ai.AiSecurityIntegrationTest";

    @Test
    void everyReferenceIsAnExistingTestMethod() throws Exception {
        SecurityCatalogue catalogue = new SecurityCatalogue(FILE);
        assertThat(catalogue.references()).as("references in the catalogue").hasSizeGreaterThan(40);
        assertThat(catalogue.broken()).as("catalogue references that are not test methods").isEmpty();
    }

    @Test
    void everyAttackInTheSuiteIsCatalogued() throws Exception {
        assertThat(new SecurityCatalogue(FILE).citedFrom(SUITE)).as("suite tests listed in the catalogue")
                .containsExactlyInAnyOrderElementsOf(SecurityCatalogue.testsOf(SUITE));
    }
}
