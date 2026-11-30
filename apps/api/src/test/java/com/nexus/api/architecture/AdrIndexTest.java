package com.nexus.api.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** ROADMAP 14.5: the README's own ADR list had stopped at 044, so the index is now checked. */
class AdrIndexTest {

    private static final Path ADRS = Path.of("..", "..", "docs", "adr");
    private static final Pattern ROW = Pattern.compile("(?m)^\\| \\[\\d{3}]\\((ADR-[^)]+\\.md)\\) \\|");

    @Test
    void theIndexListsEveryRecordOnce() throws Exception {
        List<String> indexed = ROW.matcher(Files.readString(ADRS.resolve("README.md"))).results()
                .map(row -> row.group(1)).toList();
        try (Stream<Path> files = Files.list(ADRS)) {
            List<String> records = files.map(file -> file.getFileName().toString())
                    .filter(name -> name.startsWith("ADR-")).toList();
            assertThat(records).hasSizeGreaterThanOrEqualTo(66);
            assertThat(indexed).containsExactlyInAnyOrderElementsOf(records);
        }
    }
}
