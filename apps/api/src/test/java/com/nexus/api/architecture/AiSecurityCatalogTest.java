package com.nexus.api.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * ROADMAP 10.4: {@code docs/security/ai-security-tests.md} maps every AI threat to the test
 * that proves its control. A catalogue that cites renamed or deleted tests is worse than none:
 * it looks like coverage. This keeps it honest in both directions.
 */
class AiSecurityCatalogTest {

    static final Path CATALOGUE = Path.of("..", "..", "docs", "security", "ai-security-tests.md");
    private static final Pattern REFERENCE = Pattern.compile("`([a-z][a-zA-Z.]*\\.[A-Z][A-Za-z]*)#([a-z][A-Za-z]*)`");

    private static List<String[]> references() throws IOException {
        Matcher m = REFERENCE.matcher(Files.readString(CATALOGUE, StandardCharsets.UTF_8));
        List<String[]> found = new ArrayList<>();
        while (m.find()) {
            found.add(new String[] {m.group(1), m.group(2)});
        }
        return found;
    }

    @Test
    void everyReferenceIsAnExistingTestMethod() throws IOException {
        List<String[]> references = references();
        assertThat(references).as("references in the catalogue").hasSizeGreaterThan(40);
        List<String> broken = new ArrayList<>();
        for (String[] ref : references) {
            try {
                // initialize=false: loading an integration test must not start its containers.
                Class<?> type = Class.forName("com.nexus.api." + ref[0], false, getClass().getClassLoader());
                boolean isTest = Arrays.stream(type.getDeclaredMethods())
                        .anyMatch(method -> method.getName().equals(ref[1])
                                && method.isAnnotationPresent(Test.class));
                if (!isTest) {
                    broken.add(ref[0] + "#" + ref[1]);
                }
            } catch (ClassNotFoundException missing) {
                broken.add(ref[0] + "#" + ref[1] + " (no such class)");
            }
        }
        assertThat(broken).as("catalogue references that are not @Test methods").isEmpty();
    }

    @Test
    void everyAttackInTheSuiteIsCatalogued() throws Exception {
        Set<String> catalogued = new LinkedHashSet<>();
        for (String[] ref : references()) {
            if (ref[0].equals("ai.AiSecurityIntegrationTest")) {
                catalogued.add(ref[1]);
            }
        }
        Set<String> suite = new LinkedHashSet<>();
        for (Method method : Class.forName("com.nexus.api.ai.AiSecurityIntegrationTest", false,
                getClass().getClassLoader()).getDeclaredMethods()) {
            if (method.isAnnotationPresent(Test.class)) {
                suite.add(method.getName());
            }
        }
        assertThat(catalogued).as("suite tests listed in the catalogue").containsExactlyInAnyOrderElementsOf(suite);
    }
}
