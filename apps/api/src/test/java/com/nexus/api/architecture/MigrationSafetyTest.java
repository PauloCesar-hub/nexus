package com.nexus.api.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * ROADMAP 12.6 / ADR-060: every migration after the baseline follows the zero-downtime rules of
 * {@link MigrationLinter} (or carries a reasoned marker). V1-V30 were applied before the rules
 * existed and are never edited (CLAUDE.md), so they are the baseline, not exceptions.
 */
class MigrationSafetyTest {

    static final int BASELINE = 30;
    private static final Path MIGRATIONS = Path.of("src", "main", "resources", "db", "migration");
    private static final Pattern VERSION = Pattern.compile("^V(\\d+)__.+\\.sql$");

    @Test
    void migrationsAfterTheBaselineAreZeroDowntimeSafe() throws IOException {
        List<MigrationLinter.Violation> violations = new ArrayList<>();
        int checked = 0;
        try (Stream<Path> files = Files.list(MIGRATIONS)) {
            for (Path file : files.sorted().toList()) {
                Matcher m = VERSION.matcher(file.getFileName().toString());
                assertThat(m.matches()).as("migration file name %s", file.getFileName()).isTrue();
                if (Integer.parseInt(m.group(1)) > BASELINE) {
                    checked++;
                    violations.addAll(MigrationLinter.lint(file.getFileName().toString(),
                            Files.readString(file, StandardCharsets.UTF_8)));
                }
            }
        }
        assertThat(violations).as("zero-downtime violations in %d migration(s) after V%d - see "
                + "docs/operations/migrations.md", checked, BASELINE).isEmpty();
    }

    @Test
    void theBaselineIsComplete() throws IOException {
        // Moving BASELINE up would silently exempt new migrations: it must match what was applied.
        try (Stream<Path> files = Files.list(MIGRATIONS)) {
            assertThat(files.map(f -> f.getFileName().toString()).filter(n -> VERSION.matcher(n).matches())
                    .map(n -> Integer.parseInt(n.substring(1, n.indexOf("__")))).filter(v -> v <= BASELINE).count())
                    .isEqualTo(BASELINE);
        }
    }
}
