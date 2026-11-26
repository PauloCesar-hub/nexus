package com.nexus.api.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.nexus.api.audit.application.query.ListAuditEventsQuery;
import com.nexus.api.audit.domain.repository.AuditEventRepository;
import com.nexus.api.deployment.application.query.DeploymentDigest;
import com.nexus.api.deployment.domain.repository.DeploymentRepository;
import com.nexus.api.deployment.domain.repository.EnvironmentRepository;
import com.nexus.api.incident.application.query.IncidentDigest;
import com.nexus.api.incident.domain.repository.AlertRuleRepository;
import com.nexus.api.incident.domain.repository.IncidentRepository;
import com.nexus.api.incident.domain.repository.MetricHistory;
import com.nexus.api.issue.application.query.IssueSummaryQuery;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.project.application.query.ProjectSummaryQuery;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.domain.repository.ProjectRepository;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Defence in depth (ADR-050): every read model the assistant uses checks the CALLER's
 * access itself, even though the endpoint already checked the project - a refusal is
 * {@code empty()} and no repository is touched.
 */
class ReadModelsAccessTest {

    private final UUID project = UUID.randomUUID();
    private final UUID caller = UUID.randomUUID();
    private final ProjectAccessService access = mock(ProjectAccessService.class);

    ReadModelsAccessTest() {
        when(access.canSee(any(), any())).thenReturn(false);
        when(access.visibleRef(any(), any())).thenReturn(Optional.empty());
    }

    @Test
    void projectSummary() {
        ProjectRepository repo = mock(ProjectRepository.class);
        assertThat(new ProjectSummaryQuery(access, repo).forMember(project, caller)).isEmpty();
        verifyNoInteractions(repo);
    }

    @Test
    void issues() {
        IssueRepository repo = mock(IssueRepository.class);
        IssueSummaryQuery query = new IssueSummaryQuery(access, repo);
        assertThat(query.byNumber(project, caller, 1)).isEmpty();
        assertThat(query.search(project, caller, Set.of(), Set.of(), "x", 10)).isEmpty();
        verifyNoInteractions(repo);
    }

    @Test
    void incidentsAndMetrics() {
        IncidentRepository incidents = mock(IncidentRepository.class);
        AlertRuleRepository rules = mock(AlertRuleRepository.class);
        MetricHistory history = mock(MetricHistory.class);
        IncidentDigest digest = new IncidentDigest(access, incidents, rules, history,
                new org.springframework.transaction.support.AbstractPlatformTransactionManager() {
                    @Override
                    protected Object doGetTransaction() {
                        return new Object();
                    }

                    @Override
                    protected void doBegin(Object tx, org.springframework.transaction.TransactionDefinition d) {
                    }

                    @Override
                    protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus s) {
                    }

                    @Override
                    protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus s) {
                    }
                });
        assertThat(digest.incidents(project, caller, false, 10)).isEmpty();
        assertThat(digest.metrics(project, caller, null, "1h")).isEmpty();
        assertThat(digest.metrics(project, caller, "error_rate", "24h")).isEmpty();
        verifyNoInteractions(incidents, rules, history);
    }

    @Test
    void deployments() {
        EnvironmentRepository environments = mock(EnvironmentRepository.class);
        DeploymentRepository deployments = mock(DeploymentRepository.class);
        assertThat(new DeploymentDigest(access, environments, deployments).recent(project, caller, null, 5)).isEmpty();
        verifyNoInteractions(environments, deployments);
    }

    @Test
    void auditNeedsThePermission() {
        OrganizationAccessService organizations = mock(OrganizationAccessService.class);
        AuditEventRepository repo = mock(AuditEventRepository.class);
        assertThat(new ListAuditEventsQuery(organizations, repo).recentFor(UUID.randomUUID(), caller, 10)).isEmpty();
        verifyNoInteractions(repo);
    }
}
