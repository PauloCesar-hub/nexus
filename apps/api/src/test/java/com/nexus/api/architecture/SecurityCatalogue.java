package com.nexus.api.architecture;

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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * Reads the {@code package.Class#method} references of a document in {@code docs/security} and
 * checks them against the real tests. A document that cites renamed or deleted tests is worse
 * than none: it looks like coverage.
 */
final class SecurityCatalogue {

    private static final Pattern REFERENCE = Pattern.compile("`([a-z][a-zA-Z.]*\\.[A-Z][A-Za-z]*)#([a-z][A-Za-z0-9]*)`");

    private final List<String[]> references = new ArrayList<>();

    SecurityCatalogue(String file) throws IOException {
        Matcher m = REFERENCE.matcher(Files.readString(Path.of("..", "..", "docs", "security", file),
                StandardCharsets.UTF_8));
        while (m.find()) {
            references.add(new String[] {m.group(1), m.group(2)});
        }
    }

    List<String[]> references() {
        return references;
    }

    /** References that are not an existing test method. */
    List<String> broken() {
        List<String> broken = new ArrayList<>();
        for (String[] ref : references) {
            try {
                if (!testsOf(ref[0]).contains(ref[1])) {
                    broken.add(ref[0] + "#" + ref[1]);
                }
            } catch (ClassNotFoundException missing) {
                broken.add(ref[0] + "#" + ref[1] + " (no such class)");
            }
        }
        return broken;
    }

    /** The tests of one class that the document cites. */
    Set<String> citedFrom(String testClass) {
        Set<String> cited = new LinkedHashSet<>();
        references.stream().filter(ref -> ref[0].equals(testClass)).forEach(ref -> cited.add(ref[1]));
        return cited;
    }

    static Set<String> testsOf(String testClass) throws ClassNotFoundException {
        // initialize=false: loading an integration test must not start its containers.
        Class<?> type = Class.forName("com.nexus.api." + testClass, false, SecurityCatalogue.class.getClassLoader());
        Set<String> tests = new LinkedHashSet<>();
        collect(type, tests);
        return tests;
    }

    /** {@code @Nested} classes included: JUnit runs their tests as part of the outer class. */
    private static void collect(Class<?> type, Set<String> tests) {
        Arrays.stream(type.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(Test.class)
                        || method.isAnnotationPresent(ParameterizedTest.class))
                .map(Method::getName).forEach(tests::add);
        Arrays.stream(type.getDeclaredClasses())
                .filter(nested -> nested.isAnnotationPresent(Nested.class))
                .forEach(nested -> collect(nested, tests));
    }
}
