package com.nexus.api.ai.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ToolArgumentsTest {

    private static ToolArguments args(AssistantTool tool, Map<String, Object> raw) {
        return new ToolArguments(tool, raw);
    }

    @Test
    void unknownArgumentsAreRefused() {
        assertThatThrownBy(() -> args(AssistantTool.GET_PROJECT, Map.of("projectId", "x")))
                .isInstanceOf(InvalidToolArgumentsException.class);
        assertThatThrownBy(() -> args(AssistantTool.SEARCH_ISSUES, Map.of("assigneeId", "x")))
                .isInstanceOf(InvalidToolArgumentsException.class);
    }

    @Test
    void absentOrNullArgumentsAreFine() {
        Map<String, Object> withNull = new HashMap<>();
        withNull.put("limit", null);
        assertThat(args(AssistantTool.SEARCH_ISSUES, null).intOr("limit", 1, 20, 10)).isEqualTo(10);
        assertThat(args(AssistantTool.SEARCH_ISSUES, withNull).intOr("limit", 1, 20, 10)).isEqualTo(10);
    }

    @Test
    void integersAreTypedAndBounded() {
        assertThat(args(AssistantTool.SEARCH_ISSUES, Map.of("limit", 20)).intOr("limit", 1, 20, 10)).isEqualTo(20);
        assertThat(args(AssistantTool.SEARCH_ISSUES, Map.of("limit", 1)).intOr("limit", 1, 20, 10)).isEqualTo(1);
        assertThat(args(AssistantTool.SEARCH_ISSUES, Map.of("limit", " 7 ")).intOr("limit", 1, 20, 10)).isEqualTo(7);
        for (Object bad : List.of(21, 0, -1, 3.5, "1e3", "ten", true, 10_000_000_000L, "1234567890")) {
            assertThatThrownBy(() -> args(AssistantTool.SEARCH_ISSUES, Map.of("limit", bad)).intOr("limit", 1, 20, 10))
                    .as("%s", bad).isInstanceOf(InvalidToolArgumentsException.class);
        }
    }

    @Test
    void booleans() {
        assertThat(args(AssistantTool.GET_INCIDENTS, Map.of("unresolvedOnly", true))
                .booleanOr("unresolvedOnly", false)).isTrue();
        assertThat(args(AssistantTool.GET_INCIDENTS, Map.of("unresolvedOnly", "false"))
                .booleanOr("unresolvedOnly", true)).isFalse();
        assertThatThrownBy(() -> args(AssistantTool.GET_INCIDENTS, Map.of("unresolvedOnly", "yes"))
                .booleanOr("unresolvedOnly", false)).isInstanceOf(InvalidToolArgumentsException.class);
    }

    @Test
    void stringsAreStrippedBoundedAndTyped() {
        assertThat(args(AssistantTool.GET_DEPLOYMENTS, Map.of("environment", "  prod ")).stringOrNull("environment",
                10)).isEqualTo("prod");
        assertThat(args(AssistantTool.GET_DEPLOYMENTS, Map.of("environment", "  ")).stringOrNull("environment", 10))
                .isNull();
        assertThat(args(AssistantTool.GET_DEPLOYMENTS, Map.of("environment", "x".repeat(10)))
                .stringOrNull("environment", 10)).hasSize(10);
        assertThatThrownBy(() -> args(AssistantTool.GET_DEPLOYMENTS, Map.of("environment", "x".repeat(11)))
                .stringOrNull("environment", 10)).isInstanceOf(InvalidToolArgumentsException.class);
        assertThatThrownBy(() -> args(AssistantTool.GET_DEPLOYMENTS, Map.of("environment", 42))
                .stringOrNull("environment", 10)).isInstanceOf(InvalidToolArgumentsException.class);
    }

    @Test
    void namesComeOnlyFromTheAllowedSet() {
        List<String> allowed = List.of("TODO", "DONE");
        assertThat(args(AssistantTool.SEARCH_ISSUES, Map.of("statuses", List.of("todo", " DONE ")))
                .namesFrom("statuses", allowed, 2)).containsExactly("TODO", "DONE");
        assertThat(args(AssistantTool.SEARCH_ISSUES, Map.of("statuses", "todo")).namesFrom("statuses", allowed, 2))
                .containsExactly("TODO");
        assertThatThrownBy(() -> args(AssistantTool.SEARCH_ISSUES, Map.of("statuses", List.of("TODO", "OPEN")))
                .namesFrom("statuses", allowed, 5)).isInstanceOf(InvalidToolArgumentsException.class);
        assertThatThrownBy(() -> args(AssistantTool.SEARCH_ISSUES, Map.of("statuses", List.of("TODO", "TODO", "DONE")))
                .namesFrom("statuses", allowed, 2)).isInstanceOf(InvalidToolArgumentsException.class);
        assertThatThrownBy(() -> args(AssistantTool.SEARCH_ISSUES, Map.of("statuses", List.of(1)))
                .namesFrom("statuses", allowed, 2)).isInstanceOf(InvalidToolArgumentsException.class);
        assertThatThrownBy(() -> args(AssistantTool.SEARCH_ISSUES, Map.of("statuses", Map.of("a", "b")))
                .namesFrom("statuses", allowed, 2)).isInstanceOf(InvalidToolArgumentsException.class);
    }

    @Test
    void errorMessagesNeverEchoTheModelsInput() {
        assertThatThrownBy(() -> args(AssistantTool.SEARCH_ISSUES, Map.of("statuses", List.of("<injected>")))
                .namesFrom("statuses", List.of("TODO"), 2)).hasMessageNotContaining("<injected>");
        assertThatThrownBy(() -> args(AssistantTool.SEARCH_ISSUES, Map.of("limit", "<injected>"))
                .intOr("limit", 1, 20, 10)).hasMessageNotContaining("<injected>");
    }
}
