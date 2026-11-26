package com.nexus.api.ai.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class AssistantToolTest {

    @Test
    void theToolSetIsExactlyTheRoadmapsReadOnlyList() {
        assertThat(Arrays.stream(AssistantTool.values()).map(AssistantTool::wireName))
                .containsExactly("get_project", "get_issue", "search_issues", "find_related_issues", "get_incidents", "get_deployments",
                        "get_metrics", "get_audit_events");
    }

    /** The scope (organization, project, user) is fixed by the server: no tool may take an id or a scope. */
    @Test
    void noToolTakesAScopeArgument() {
        for (AssistantTool tool : AssistantTool.values()) {
            for (String argument : tool.argumentNames()) {
                String lower = argument.toLowerCase(Locale.ROOT);
                assertThat(lower).as("%s.%s", tool, argument)
                        .doesNotEndWith("id").doesNotContain("organization").doesNotContain("project")
                        .doesNotContain("tenant").doesNotContain("user");
            }
        }
    }

    @Test
    void lookupIsExactNeverNormalised() {
        assertThat(AssistantTool.byWireName("get_issue")).contains(AssistantTool.GET_ISSUE);
        assertThat(AssistantTool.byWireName("GET_ISSUE")).isEmpty();
        assertThat(AssistantTool.byWireName(" get_issue")).isEmpty();
        assertThat(AssistantTool.byWireName(null)).isEmpty();
    }

    @Test
    void schemasForbidExtraProperties() {
        for (AssistantTool tool : AssistantTool.values()) {
            assertThat(tool.parameters()).containsEntry("type", "object").containsEntry("additionalProperties", false);
        }
    }
}
