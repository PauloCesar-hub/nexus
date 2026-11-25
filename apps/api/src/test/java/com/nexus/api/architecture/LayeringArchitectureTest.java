package com.nexus.api.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * ROADMAP 1.8: the architecture rules from CLAUDE.md, as tests, so they stop
 * depending on reviewers remembering them. Pure unit test (no Spring).
 */
class LayeringArchitectureTest {

    /** EVERY bounded context. A missing one is silently unchecked: deployment, incident and team
     *  were, until 8.5 (their events leaked domain enums to audit - R6). {@link #everyBoundedContextIsChecked}
     *  guards it: the context packages that exist must equal this list. */
    private static final List<String> CONTEXTS = List.of("identity", "organization", "project", "issue",
            "audit", "notification", "realtime", "deployment", "incident", "team", "automation", "ai");

    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.nexus.api");

    /**
     * Guards against vacuous passes: the rules below match package patterns,
     * so a typo or a package rename would make them check nothing and pass.
     */
    /** Layers a context does not have YET. "ai" (ROADMAP 10.1) has only the provider port and its
     *  adapter; 10.2 adds the assistant endpoint and its tools and MUST empty this map. */
    private static final java.util.Map<String, List<String>> NOT_YET = java.util.Map.of(
            "ai", List.of("domain", "interfaces"));

    @Test
    void everyLayerOfEveryContextIsActuallyImported() {
        for (String context : CONTEXTS) {
            for (String layer : List.of("domain", "application", "infrastructure", "interfaces")) {
                if (NOT_YET.getOrDefault(context, List.of()).contains(layer)) {
                    assertThat(PRODUCTION.stream().filter(c -> c.getPackageName()
                            .startsWith("com.nexus.api." + context + "." + layer)).count())
                            .as("%s.%s exists now - remove it from NOT_YET", context, layer)
                            .isZero();
                    continue;
                }
                String pkg = "com.nexus.api." + context + "." + layer;
                assertThat(PRODUCTION.stream().filter(c -> c.getPackageName().startsWith(pkg)).count())
                        .as("classes imported from %s", pkg)
                        .isPositive();
            }
        }
    }

    /** R1 - shared is a kernel: it must not know any bounded context. */
    @Test
    void sharedDependsOnNoBoundedContext() {
        noClasses().that().resideInAPackage("com.nexus.api.shared..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.nexus.api.identity..", "com.nexus.api.organization..",
                        "com.nexus.api.project..", "com.nexus.api.issue..")
                .because("shared is the kernel every context depends on - a dependency back is a cycle")
                .check(PRODUCTION);
    }

    /** R2 - domain is the core: no outward dependencies. */
    @Test
    void domainDependsOnNoOuterLayer() {
        noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "..application..", "..infrastructure..", "..interfaces..")
                .check(PRODUCTION);
    }

    /** R3 - application talks to ports, never to Spring Data or adapters. */
    @Test
    void applicationDoesNotUseSpringDataOrInfrastructure() {
        noClasses().that().resideInAPackage("..application..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.springframework.data..", "..infrastructure..")
                .check(PRODUCTION);
    }

    /**
     * R4 - Spring Data repositories live behind adapters. Explicit exceptions:
     * messaging adapters ({@code infrastructure.messaging}, ADR-032/033) may use
     * Spring Data REDIS as a Pub/Sub transport, and rate limiter stores
     * ({@code infrastructure.ratelimit}, ADR-036) for Lua scripts - neither is
     * persistence, and neither may touch anything else of Spring Data.
     */
    @Test
    void springDataOnlyInInfrastructurePersistence() {
        noClasses().that().resideOutsideOfPackages("..infrastructure.persistence..",
                        "..infrastructure.messaging..", "..infrastructure.ratelimit..")
                .should().dependOnClassesThat().resideInAPackage("org.springframework.data..")
                .check(PRODUCTION);
        noClasses().that().resideInAnyPackage("..infrastructure.messaging..", "..infrastructure.ratelimit..")
                .should().dependOnClassesThat().resideInAnyPackage("org.springframework.data.jpa..",
                        "org.springframework.data.repository..", "org.springframework.data.domain..")
                .check(PRODUCTION);
    }

    /** R5 - domain repositories are ports. */
    @Test
    void domainRepositoriesAreInterfaces() {
        classes().that().resideInAPackage("..domain.repository..")
                .and().haveSimpleNameNotEndingWith("package-info")
                .should().beInterfaces()
                .check(PRODUCTION);
    }

    /** The list above is complete: a new context cannot silently escape R1/R6 (ADR-042). */
    @Test
    void everyBoundedContextIsChecked() {
        java.util.Set<String> onDisk = PRODUCTION.stream().map(c -> c.getPackageName())
                .filter(p -> p.startsWith("com.nexus.api."))
                .map(p -> p.substring("com.nexus.api.".length()).split("\\.")[0])
                .filter(context -> !context.equals("shared"))
                .collect(java.util.stream.Collectors.toSet());
        assertThat(onDisk).containsExactlyInAnyOrderElementsOf(CONTEXTS);
    }

    /** R6 - a context reaches another only through its application layer. */
    @Test
    void contextsTalkOnlyThroughApplicationLayer() {
        for (String context : CONTEXTS) {
            for (String other : CONTEXTS) {
                if (context.equals(other)) {
                    continue;
                }
                ArchRule rule = noClasses().that().resideInAPackage("com.nexus.api." + context + "..")
                        .should().dependOnClassesThat().resideInAnyPackage(
                                "com.nexus.api." + other + ".domain..",
                                "com.nexus.api." + other + ".infrastructure..",
                                "com.nexus.api." + other + ".interfaces..")
                        .because("cross-context calls go through the other context's application services "
                                + "and reference aggregates by UUID (CLAUDE.md)");
                rule.check(PRODUCTION);
            }
        }
    }
}
