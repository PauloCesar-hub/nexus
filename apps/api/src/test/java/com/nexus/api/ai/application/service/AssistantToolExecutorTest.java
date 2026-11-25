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
    private final AssistantScope scope = new AssistantScope(UUID.randomUUID(), UUID.randomUUID(), "AST",
            UUID.randomUUID());

    private AssistantToolExecutor executor(int maxChars) {
        return new AssistantToolExecutor(projects, issues, incidents, deployments, audit, maxChars);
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
    void aRefusedAuditReadIsForbiddenOthersAreNotFound() {
        when(audit.recentFor(any(), any(), anyInt())).thenReturn(Optional.empty());
        when(incidents.incidents(any(), any(), any(Boolean.class), anyInt())).thenReturn(Optional.empty());

        assertThat(executor(16_000).execute(scope, AssistantTool.GET_AUDIT_EVENTS, Map.of()).outcome())
                .isEqualTo("forbidden");
        assertThat(executor(16_000).execute(scope, AssistantTool.GET_INCIDENTS, Map.of()).outcome())
                .isEqualTo("not_found");
        verify(audit).recentFor(scope.organizationId(), scope.callerId(), 10);
    }
}
