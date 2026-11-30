package com.nexus.api.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** ROADMAP 14.4: every alert links to its own runbook section, and every section has its alert. */
class AlertRunbooksTest {

    private static final Path ROOT = Path.of("..", "..");
    private static final String RUNBOOKS = "docs/operations/runbooks.md";
    private static final Pattern SECTION = Pattern.compile("(?m)^## (Nexus\\w+)$");

    @Test
    void everyAlertLinksToItsOwnRunbookSection() throws IOException {
        Map<String, String> runbooks = runbooksByAlert();
        assertThat(runbooks).as("alerts found").hasSizeGreaterThanOrEqualTo(8);
        runbooks.forEach((alert, runbook) -> assertThat(runbook).as(alert)
                .isEqualTo(RUNBOOKS + "#" + alert.toLowerCase(Locale.ROOT)));
    }

    @Test
    void theSectionsAreExactlyTheAlerts() throws IOException {
        Matcher m = SECTION.matcher(Files.readString(ROOT.resolve(RUNBOOKS)));
        List<String> sections = m.results().map(r -> r.group(1)).toList();
        assertThat(sections).containsExactlyInAnyOrderElementsOf(runbooksByAlert().keySet());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> runbooksByAlert() throws IOException {
        Map<String, Object> file = new Yaml().load(
                Files.readString(ROOT.resolve("infra/observability/alert-rules.yml")));
        Map<String, String> runbooks = new LinkedHashMap<>();
        for (Map<String, Object> group : (List<Map<String, Object>>) file.get("groups")) {
            for (Map<String, Object> rule : (List<Map<String, Object>>) group.get("rules")) {
                if (rule.containsKey("alert")) {
                    runbooks.put((String) rule.get("alert"),
                            String.valueOf(((Map<String, Object>) rule.get("annotations")).get("runbook")));
                }
            }
        }
        return runbooks;
    }
}
