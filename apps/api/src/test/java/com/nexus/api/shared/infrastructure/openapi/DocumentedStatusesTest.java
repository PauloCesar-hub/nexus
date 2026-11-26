package com.nexus.api.shared.infrastructure.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * springdoc cannot see {@code ResponseEntity.status(CREATED)} in a method body, so it would
 * document 200 (ADR-051). Every handler that answers 201/202/204 must say so with
 * {@code @ApiResponse(responseCode = ...)}, or the contract lies to generated clients.
 */
class DocumentedStatusesTest {

    private static final Pattern MAPPING = Pattern.compile("(?m)^[ \\t]*@(Get|Post|Put|Patch|Delete)Mapping\\b");
    private static final Map<String, String> STATUS_IN_CODE = Map.of(
            "HttpStatus.CREATED", "201", "HttpStatus.ACCEPTED", "202", "noContent()", "204");

    @Test
    void everyNon200HandlerDocumentsItsStatus() throws IOException {
        List<String> undocumented = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java/com/nexus/api"))) {
            for (Path file : files.filter(f -> f.toString().endsWith("Controller.java")).toList()) {
                String source = Files.readString(file);
                Matcher m = MAPPING.matcher(source);
                List<Integer> starts = new ArrayList<>();
                while (m.find()) {
                    starts.add(m.start());
                }
                for (int i = 0; i < starts.size(); i++) {
                    int from = i == 0 ? 0 : starts.get(i - 1);
                    int to = i + 1 < starts.size() ? starts.get(i + 1) : source.length();
                    String annotations = source.substring(from, starts.get(i));
                    String body = source.substring(starts.get(i), to);
                    int handler = i + 1;
                    STATUS_IN_CODE.forEach((code, status) -> {
                        if (body.contains(code) && !annotations.contains("responseCode = \"" + status + "\"")) {
                            undocumented.add(file.getFileName() + " #" + handler + " answers " + status);
                        }
                    });
                }
            }
        }
        assertThat(undocumented).isEmpty();
    }
}
