package com.nexus.api.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.nexus.api.ai.domain.model.AssistantTool;
import com.nexus.api.audit.application.query.ListAuditEventsQuery;
import com.nexus.api.deployment.application.query.DeploymentDigest;
import com.nexus.api.incident.application.query.IncidentDigest;
import com.nexus.api.issue.application.query.IssueSummary;
import com.nexus.api.issue.application.query.IssueSummaryQuery;
import com.nexus.api.project.application.query.ProjectSummary;
import com.nexus.api.project.application.query.ProjectSummaryQuery;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AssistantToolExecutorTest {

    private final ProjectSummaryQuery projects = mock(ProjectSummaryQuery.class);
    private final IssueSummaryQuery issues = mock(IssueSummaryQuery.class);
    private final IncidentDigest incidents = mock(IncidentDigest.class);
    private final DeploymentDigest deployments = mock(DeploymentDigest.class);
    private final ListAuditEventsQuery audit = mock(ListAuditEventsQuery.class);
    private final IssueRetrieval retrieval = mock(IssueRetrieval.class);
    private final AssistantScope scope = new AssistantScope(UUID.randomUUID(), UUID.randomUUID(), "AST",
            UUID.randomUUID());

    private AssistantToolExecutor executor(int maxChars) {
        return new AssistantToolExecutor(projects, issues, incidents, deployments, audit, retrieval, maxChars);
    }

    @Test
    void anotherProjectsKeyNeverReachesTheQuery() {
        ToolOutcome outcome = executor(16_000).execute(scope, AssistantTool.GET_ISSUE, Map.of("key", "ELS-1"));

        assertThat(outcome.outcome()).isEqualTo("not_found");
        verifyNoInteractions(issues);
    }

    @Test
    void keysAreReadInsideTheScopeWhateverTheirSpelling() {
        when(issues.byNumber(any(), any(), anyInt())).thenReturn(Optional.empty());
        for (String key : new String[] {"AST-12", "ast-12", "12", "#12", " AST-12 "}) {
            executor(16_000).execute(scope, AssistantTool.GET_ISSUE, Map.of("key", key));
        }
        verify(issues, org.mockito.Mockito.times(5)).byNumber(scope.projectId(), scope.callerId(), 12);
    }

    @Test
    void theCallerAndProjectComeFromTheScopeOnly() {
        when(projects.forMember(scope.projectId(), scope.callerId())).thenReturn(Optional.of(new ProjectSummary(
                scope.projectId(), scope.organizationId(), "AST", "n", null, "ORGANIZATION", false, Instant.EPOCH)));

        assertThat(executor(16_000).execute(scope, AssistantTool.GET_PROJECT, Map.of()).outcome()).isEqualTo("ok");
        verify(projects).forMember(scope.projectId(), scope.callerId());
    }

    @Test
    void aResultOverTheCapIsNotSent() {
        when(issues.byNumber(any(), any(), anyInt())).thenReturn(Optional.of(new IssueSummary("AST-1", "t",
                "x".repeat(500), "TODO", "LOW", null, null, Instant.EPOCH, Instant.EPOCH)));

        ToolOutcome small = executor(400).execute(scope, AssistantTool.GET_ISSUE, Map.of("key", "1"));
        ToolOutcome big = executor(16_000).execute(scope, AssistantTool.GET_ISSUE, Map.of("key", "1"));

        assertThat(small.outcome()).isEqualTo("result_too_large");
        assertThat(small.content()).doesNotContain("xxxx");
        assertThat(big.outcome()).isEqualTo("ok");
    }

    @Test
    void metricArgumentsAreValidatedAndPassedThrough() {
        when(incidents.metrics(any(), any(), any(), any())).thenReturn(Optional.empty());
        AssistantToolExecutor executor = executor(16_000);

        executor.execute(scope, AssistantTool.GET_METRICS, Map.of());
        executor.execute(scope, AssistantTool.GET_METRICS, Map.of("metric", "http.error_rate", "window", "24h"));
        verify(incidents).metrics(scope.projectId(), scope.callerId(), null, "1h");
        verify(incidents).metrics(scope.projectId(), scope.callerId(), "http.error_rate", "24h");
        for (Map<String, Object> bad : java.util.List.<Map<String, Object>>of(Map.of("window", "7d"),
                Map.of("window", "1H"), Map.of("metric", "x\"} or up{"), Map.of("metric", "Up Time"))) {
            assertThat(executor.execute(scope, AssistantTool.GET_METRICS, bad).outcome()).as("%s", bad)
                    .isEqualTo("invalid_arguments");
        }
        org.mockito.Mockito.verifyNoMoreInteractions(incidents);
    }

    @Test
    void aRefusedAuditReadIsForbiddenOthersAreNotFound() {
        when(audit.recentFor(any(), any(), anyInt())).thenReturn(Optional.empty());
        when(incidents.incidents(any(), any(), any(Boolean.class), anyInt())).thenReturn(Optional.empty());

        assertThat(executor(16_000).execute(scope, AssistantTool.GET_AUDIT_EVENTS, Map.of()).outcome())
                .isEqualTo("forbidden");
        assertThat(executor(16_000).execute(scope, AssistantTool.GET_INCIDENTS, Map.of()).outcome())
                .isEqualTo("not_found");
        verify(audit).recentFor(scope.organizationId(), scope.callerId(), 10);
    }

    // --- find_related_issues (ADR-054)

    @Test
    void retrievalIsNeitherOfferedNorRunWhenItIsOff() {
        when(retrieval.enabled()).thenReturn(false);
        AssistantToolExecutor executor = executor(16_000);

        assertThat(executor.available()).doesNotContain(AssistantTool.FIND_RELATED_ISSUES)
                .hasSize(AssistantTool.all().size() - 1);
        ToolOutcome outcome = executor.execute(scope, AssistantTool.FIND_RELATED_ISSUES, Map.of("text", "login"));

        assertThat(outcome.outcome()).isEqualTo("unknown_tool");
        verify(retrieval, org.mockito.Mockito.never()).related(any(), any(), anyInt());
    }

    @Test
    void retrievalRunsInTheServerScopeWithValidatedArguments() {
        when(retrieval.enabled()).thenReturn(true);
        when(retrieval.related(any(), any(), anyInt())).thenReturn(Optional.of(java.util.List.of()));
        AssistantToolExecutor executor = executor(16_000);

        assertThat(executor.available()).contains(AssistantTool.FIND_RELATED_ISSUES);
        assertThat(executor.execute(scope, AssistantTool.FIND_RELATED_ISSUES,
                Map.of("text", "  users cannot log in  ", "limit", 3)).outcome()).isEqualTo("ok");
        verify(retrieval).related(scope, "users cannot log in", 3);

        assertThat(executor.execute(scope, AssistantTool.FIND_RELATED_ISSUES, Map.of()).outcome())
                .isEqualTo("invalid_arguments");
        assertThat(executor.execute(scope, AssistantTool.FIND_RELATED_ISSUES,
                Map.of("text", "x".repeat(IssueRetrieval.MAX_TEXT + 1))).outcome()).isEqualTo("invalid_arguments");
        assertThat(executor.execute(scope, AssistantTool.FIND_RELATED_ISSUES,
                Map.of("text", "a", "limit", IssueRetrieval.MAX_LIMIT + 1)).outcome()).isEqualTo("invalid_arguments");
        assertThat(executor.execute(scope, AssistantTool.FIND_RELATED_ISSUES,
                Map.of("text", "a", "projectId", UUID.randomUUID().toString())).outcome())
                .isEqualTo("invalid_arguments");
        verify(retrieval, org.mockito.Mockito.times(1)).related(any(), any(), anyInt());
    }

    @Test
    void aFailedEmbeddingIsAToolErrorNotAFailedQuestion() {
        when(retrieval.enabled()).thenReturn(true);
        when(retrieval.related(any(), any(), anyInt())).thenThrow(new AiUnavailableException("timeout", null));

        ToolOutcome outcome = executor(16_000).execute(scope, AssistantTool.FIND_RELATED_ISSUES,
                Map.of("text", "login"));

        assertThat(outcome.outcome()).isEqualTo("unavailable");
        assertThat(outcome.content()).contains("search_issues").doesNotContain("timeout");
    }
}
