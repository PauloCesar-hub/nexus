package com.nexus.api.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.Locale;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

class LocaleArchitectureTest {

    @Test
    void productionCodeNeverConvertsCaseWithTheDefaultLocale() {
        LocaleRules.CASE_CONVERSION_NAMES_ITS_LOCALE.check(new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.nexus.api"));
    }

    /** The rule must catch each wrong form, and only those. */
    @Test
    void theRuleCatchesCallsAndMethodReferencesButNotLocaleRoot() {
        assertThat(violates(LowerCall.class)).isTrue();
        assertThat(violates(UpperCall.class)).isTrue();
        assertThat(violates(Reference.class)).isTrue();
        assertThat(violates(WithLocale.class)).isFalse();
    }

    private static boolean violates(Class<?> fixture) {
        return LocaleRules.CASE_CONVERSION_NAMES_ITS_LOCALE
                .evaluate(new ClassFileImporter().importClasses(fixture)).hasViolation();
    }

    static final class LowerCall {
        String convert(String s) {
            return s.toLowerCase();
        }
    }

    static final class UpperCall {
        String convert(String s) {
            return s.toUpperCase();
        }
    }

    static final class Reference {
        UnaryOperator<String> convert() {
            return String::toLowerCase;
        }
    }

    static final class WithLocale {
        String convert(String s) {
            return s.toLowerCase(Locale.ROOT) + s.toUpperCase(Locale.ROOT);
        }
    }
}
