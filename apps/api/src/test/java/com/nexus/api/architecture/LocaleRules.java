package com.nexus.api.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.AccessTarget.CodeUnitAccessTarget;
import com.tngtech.archunit.lang.ArchRule;
import java.util.Set;

/** Case conversion must name its locale: the default one depends on the machine (CLAUDE.md). */
final class LocaleRules {

    private static final Set<String> CONVERSIONS = Set.of("toLowerCase", "toUpperCase");

    /** Calls and method references ({@code String::toLowerCase}) alike. */
    static final ArchRule CASE_CONVERSION_NAMES_ITS_LOCALE = noClasses().should()
            .accessTargetWhere(DescribedPredicate.describe("is String.toLowerCase() or toUpperCase() without a Locale",
                    (JavaAccess<?> access) -> access.getTarget() instanceof CodeUnitAccessTarget target
                            && target.getOwner().isEquivalentTo(String.class)
                            && CONVERSIONS.contains(target.getName())
                            && target.getRawParameterTypes().isEmpty()))
            .because("a Turkish default locale turns I into a dotless i; use Locale.ROOT");

    private LocaleRules() {
    }
}
