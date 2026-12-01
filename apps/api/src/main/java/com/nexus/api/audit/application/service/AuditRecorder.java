package com.nexus.api.audit.application.service;

import com.nexus.api.audit.domain.model.AuditEvent;
import com.nexus.api.audit.domain.model.AuditEventType;
import com.nexus.api.audit.domain.repository.AuditEventRepository;
import com.nexus.api.automation.application.event.AutomationCreated;
import com.nexus.api.automation.application.event.AutomationDisabled;
import com.nexus.api.automation.application.event.AutomationEnabled;
import com.nexus.api.automation.application.event.AutomationRan;
import com.nexus.api.deployment.application.event.DeploymentRequested;
import com.nexus.api.deployment.application.event.DeploymentStatusChanged;
import com.nexus.api.deployment.application.event.EnvironmentArchived;
import com.nexus.api.deployment.application.event.EnvironmentCreated;
import com.nexus.api.deployment.application.event.EnvironmentRestored;
import com.nexus.api.deployment.application.event.EnvironmentUpdated;
import com.nexus.api.incident.application.event.AlertRuleCreated;
import com.nexus.api.incident.application.event.AlertRuleDisabled;
import com.nexus.api.incident.application.event.IncidentNoteAdded;
import com.nexus.api.ai.application.event.AssistantQuestionAnswered;
import com.nexus.api.incident.application.event.IncidentOpened;
import com.nexus.api.incident.application.event.IncidentStatusChanged;
import com.nexus.api.team.application.event.TeamArchived;
import com.nexus.api.team.application.event.TeamCreated;
import com.nexus.api.team.application.event.TeamMemberAdded;
import com.nexus.api.team.application.event.TeamMemberRemoved;
import com.nexus.api.team.application.event.TeamRestored;
import com.nexus.api.team.application.event.TeamUpdated;
import com.nexus.api.identity.application.event.AccountDeactivated;
import com.nexus.api.identity.application.event.EmailVerified;
import com.nexus.api.identity.application.event.ExternalAccountProvisioned;
import com.nexus.api.identity.application.event.LoggedIn;
import com.nexus.api.identity.application.event.LoggedOut;
import com.nexus.api.identity.application.event.PasswordChanged;
import com.nexus.api.identity.application.event.RefreshTokenReuseDetected;
import com.nexus.api.identity.application.event.UserRegistered;
import com.nexus.api.issue.application.event.AssigneeRemovedOnAccessLoss;
import com.nexus.api.issue.application.event.CommentAdded;
import com.nexus.api.issue.application.event.CommentDeleted;
import com.nexus.api.issue.application.event.CommentEdited;
import com.nexus.api.issue.application.event.IssueAssigned;
import com.nexus.api.issue.application.event.IssueCreated;
import com.nexus.api.issue.application.event.IssueImported;
import com.nexus.api.issue.application.event.IssueLabelAdded;
import com.nexus.api.issue.application.event.IssueLabelRemoved;
import com.nexus.api.issue.application.event.IssueStatusChanged;
import com.nexus.api.issue.application.event.IssueTrashChanged;
import com.nexus.api.issue.application.event.IssueUpdated;
import com.nexus.api.issue.application.event.LabelCreated;
import com.nexus.api.issue.application.event.LabelDeleted;
import com.nexus.api.issue.application.event.LabelUpdated;
import com.nexus.api.organization.application.event.MemberJoinedOrganization;
import com.nexus.api.organization.application.event.MemberRemovedFromOrganization;
import com.nexus.api.organization.application.event.MemberRoleChanged;
import com.nexus.api.organization.application.event.OrganizationCreated;
import com.nexus.api.project.application.event.ProjectArchiveChanged;
import com.nexus.api.project.application.event.ProjectCreated;
import com.nexus.api.project.application.event.ProjectMembershipChanged;
import com.nexus.api.project.application.event.ProjectRepositoryChanged;
import com.nexus.api.project.application.event.ProjectVisibilityChanged;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import com.nexus.api.shared.security.TenantContext;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns integration events into audit records (ROADMAP 4.1/4.2, ADR-024).
 *
 * <p><b>BEFORE_COMMIT, in the business transaction</b> - the one sanctioned
 * exception to ADR-008 ({@code EventListenerRules} allows it only in
 * {@code audit.application}): the action and its record commit together or
 * not at all. No crash window loses a record, a failed audit write fails the
 * action ("no audit, no action"), and the request keeps ONE pool connection
 * (AFTER_COMMIT + REQUIRES_NEW would need two - ADR-023).
 *
 * <p><b>Tenant</b> (ADR-022): the event's organization when it carries one,
 * else the request's {@link TenantContext}; both present and different, or a
 * tenant-scoped event with neither, is a bug and fails the action.
 * <b>Actor</b>: the authenticated caller; for registration (anonymous) the
 * new user. <b>Metadata</b>: ids and enum values only - never titles,
 * comment bodies, names or e-mails.
 */
@Component
public class AuditRecorder {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final AuditEventRepository repository;

    public AuditRecorder(AuditEventRepository repository) {
        this.repository = repository;
    }

    // --- identity (platform level: no tenant, ROADMAP 4.4)

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(UserRegistered e) {
        repository.append(AuditEvent.record(null, e.userId(), AuditEventType.USER_REGISTERED, e.userId(), "{}",
                e.occurredAt()));
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(LoggedIn e) {
        platform(AuditEventType.LOGGED_IN, e.userId(), meta("method", "password"), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(LoggedOut e) {
        platform(AuditEventType.LOGGED_OUT, e.userId(), meta("sessionId", e.familyId()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(PasswordChanged e) {
        platform(e.viaReset() ? AuditEventType.PASSWORD_RESET : AuditEventType.PASSWORD_CHANGED, e.userId(), meta(),
                e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(AccountDeactivated e) {
        platform(AuditEventType.ACCOUNT_DEACTIVATED, e.userId(), meta(), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(EmailVerified e) {
        platform(AuditEventType.EMAIL_VERIFIED, e.userId(), meta(), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(RefreshTokenReuseDetected e) {
        platform(AuditEventType.REFRESH_TOKEN_REUSE_DETECTED, e.userId(), meta("sessionId", e.familyId()),
                e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(ExternalAccountProvisioned e) {
        platform(AuditEventType.EXTERNAL_ACCOUNT_PROVISIONED, e.userId(), meta(), e.occurredAt());
    }

    // --- organization

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(OrganizationCreated e) {
        tenantScoped(e.organizationId(), AuditEventType.ORGANIZATION_CREATED, e.organizationId(),
                meta("slug", e.slug()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(MemberJoinedOrganization e) {
        tenantScoped(e.organizationId(), AuditEventType.MEMBER_ADDED, e.userId(), meta("roleId", e.roleId()),
                e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(MemberRoleChanged e) {
        tenantScoped(e.organizationId(), AuditEventType.ROLE_CHANGED, e.userId(),
                meta("from", e.oldRole(), "to", e.newRole()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(MemberRemovedFromOrganization e) {
        tenantScoped(e.organizationId(), AuditEventType.MEMBER_REMOVED, e.userId(), meta("role", e.role()),
                e.occurredAt());
    }

    // --- project

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(ProjectCreated e) {
        tenantScoped(e.organizationId(), AuditEventType.PROJECT_CREATED, e.projectId(), meta("key", e.key()),
                e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(ProjectVisibilityChanged e) {
        tenantScoped(e.organizationId(), AuditEventType.PROJECT_VISIBILITY_CHANGED, e.projectId(),
                meta("from", e.oldVisibility(), "to", e.newVisibility()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(ProjectMembershipChanged e) {
        tenantScoped(null, e.added() ? AuditEventType.PROJECT_MEMBER_ADDED : AuditEventType.PROJECT_MEMBER_REMOVED,
                e.projectId(), meta("userId", e.userId()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(ProjectArchiveChanged e) {
        tenantScoped(null, e.archived() ? AuditEventType.PROJECT_ARCHIVED : AuditEventType.PROJECT_RESTORED,
                e.projectId(), meta(), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(ProjectRepositoryChanged e) {
        tenantScoped(null, AuditEventType.PROJECT_REPOSITORY_CHANGED, e.projectId(), meta("linked", e.linked()),
                e.occurredAt());   // the address is user text: deliberately not recorded
    }

    // --- issue

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(IssueImported e) {
        tenantScoped(null, AuditEventType.ISSUE_IMPORTED, e.issueId(),
                meta("projectId", e.projectId(), "source", e.source()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(IssueCreated e) {
        tenantScoped(null, AuditEventType.ISSUE_CREATED, e.issueId(), meta("projectId", e.projectId()),
                e.occurredAt());   // the title is user text: deliberately not recorded
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(IssueUpdated e) {
        tenantScoped(null, AuditEventType.ISSUE_UPDATED, e.issueId(), meta("fields", e.changedFields()),
                e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(IssueAssigned e) {
        tenantScoped(null, AuditEventType.ISSUE_ASSIGNED, e.issueId(),
                meta("from", e.oldAssignee(), "to", e.newAssignee()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(IssueStatusChanged e) {
        tenantScoped(null, AuditEventType.ISSUE_STATUS_CHANGED, e.issueId(),
                meta("from", e.oldStatus(), "to", e.newStatus()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(IssueTrashChanged e) {
        tenantScoped(null, e.trashed() ? AuditEventType.ISSUE_TRASHED : AuditEventType.ISSUE_RESTORED, e.issueId(),
                meta(), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(AssigneeRemovedOnAccessLoss e) {
        tenantScoped(null, AuditEventType.ISSUE_UNASSIGNED_ON_ACCESS_LOSS, e.projectId(),
                meta("userId", e.userId(), "issueCount", e.issueCount()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(CommentAdded e) {
        tenantScoped(null, AuditEventType.COMMENT_ADDED, e.issueId(), meta("commentId", e.commentId()),
                e.occurredAt());   // the body is user text: deliberately not recorded
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(CommentEdited e) {
        tenantScoped(null, AuditEventType.COMMENT_EDITED, e.issueId(), meta("commentId", e.commentId()),
                e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(CommentDeleted e) {
        tenantScoped(null, AuditEventType.COMMENT_DELETED, e.issueId(), meta("commentId", e.commentId()),
                e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(LabelCreated e) {
        tenantScoped(null, AuditEventType.LABEL_CREATED, e.labelId(), meta("projectId", e.projectId()),
                e.occurredAt());   // the label's name is user text: not recorded
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(LabelUpdated e) {
        tenantScoped(null, AuditEventType.LABEL_UPDATED, e.labelId(), meta("projectId", e.projectId()),
                e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(LabelDeleted e) {
        tenantScoped(null, AuditEventType.LABEL_DELETED, e.labelId(), meta("projectId", e.projectId()),
                e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(IssueLabelAdded e) {
        tenantScoped(null, AuditEventType.ISSUE_LABEL_ADDED, e.issueId(), meta("labelId", e.labelId()),
                e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(IssueLabelRemoved e) {
        tenantScoped(null, AuditEventType.ISSUE_LABEL_REMOVED, e.issueId(), meta("labelId", e.labelId()),
                e.occurredAt());
    }

    // --- deployment (ROADMAP 8.1). The environment name is user input: not recorded.

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(EnvironmentCreated e) {
        tenantScoped(e.organizationId(), AuditEventType.ENVIRONMENT_CREATED, e.environmentId(),
                meta("projectId", e.projectId(), "tier", e.tier()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(EnvironmentUpdated e) {
        tenantScoped(e.organizationId(), AuditEventType.ENVIRONMENT_UPDATED, e.environmentId(),
                meta("projectId", e.projectId(), "tier", e.tier()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(EnvironmentArchived e) {
        tenantScoped(e.organizationId(), AuditEventType.ENVIRONMENT_ARCHIVED, e.environmentId(),
                meta("projectId", e.projectId(), "tier", e.tier()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(EnvironmentRestored e) {
        tenantScoped(e.organizationId(), AuditEventType.ENVIRONMENT_RESTORED, e.environmentId(),
                meta("projectId", e.projectId(), "tier", e.tier()), e.occurredAt());
    }

    // --- deployment engine (ROADMAP 8.2). The release is user input: not recorded.

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(DeploymentRequested e) {
        tenantScoped(e.organizationId(), AuditEventType.DEPLOYMENT_REQUESTED, e.deploymentId(),
                meta("projectId", e.projectId(), "environmentId", e.environmentId()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(DeploymentStatusChanged e) {
        Map<String, Object> metadata = meta("projectId", e.projectId(), "environmentId", e.environmentId(),
                "from", e.from(), "to", e.to());
        if (e.failedStep() != null) {
            metadata.put("failedStep", e.failedStep());
        }
        tenantScoped(e.organizationId(), AuditEventType.DEPLOYMENT_STATUS_CHANGED, e.deploymentId(), metadata,
                e.occurredAt());
    }

    // --- incidents (ROADMAP 8.3). Titles and notes are user text: not recorded.

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(IncidentOpened e) {
        tenantScoped(e.organizationId(), AuditEventType.INCIDENT_OPENED, e.incidentId(), meta("projectId",
                e.projectId(), "severity", e.severity(), "source", e.source()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(IncidentStatusChanged e) {
        tenantScoped(e.organizationId(), AuditEventType.INCIDENT_STATUS_CHANGED, e.incidentId(), meta("projectId",
                e.projectId(), "from", e.from(), "to", e.to()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(IncidentNoteAdded e) {
        tenantScoped(e.organizationId(), AuditEventType.INCIDENT_NOTE_ADDED, e.incidentId(),
                meta("projectId", e.projectId()), e.occurredAt());
    }

    /** ADR-050: the question and the answer are never recorded - only the tool count and the outcome code. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(AssistantQuestionAnswered e) {
        tenantScoped(e.organizationId(), AuditEventType.ASSISTANT_QUESTION_ANSWERED, e.projectId(),
                meta("projectId", e.projectId(), "toolCalls", e.toolCalls(), "outcome", e.outcome()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(AlertRuleCreated e) {
        tenantScoped(e.organizationId(), AuditEventType.ALERT_RULE_CREATED, e.alertRuleId(),
                meta("projectId", e.projectId(), "severity", e.severity()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(AlertRuleDisabled e) {
        tenantScoped(e.organizationId(), AuditEventType.ALERT_RULE_DISABLED, e.alertRuleId(),
                meta("projectId", e.projectId()), e.occurredAt());
    }

    // --- teams (ROADMAP 8.4). Names and descriptions are user text: not recorded.

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(TeamCreated e) {
        tenantScoped(e.organizationId(), AuditEventType.TEAM_CREATED, e.teamId(), meta(), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(TeamUpdated e) {
        tenantScoped(e.organizationId(), AuditEventType.TEAM_UPDATED, e.teamId(), meta(), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(TeamArchived e) {
        tenantScoped(e.organizationId(), AuditEventType.TEAM_ARCHIVED, e.teamId(), meta(), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(TeamRestored e) {
        tenantScoped(e.organizationId(), AuditEventType.TEAM_RESTORED, e.teamId(), meta(), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(TeamMemberAdded e) {
        tenantScoped(e.organizationId(), AuditEventType.TEAM_MEMBER_ADDED, e.teamId(), meta("userId", e.userId()),
                e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(TeamMemberRemoved e) {
        tenantScoped(e.organizationId(), AuditEventType.TEAM_MEMBER_REMOVED, e.teamId(), meta("userId", e.userId()),
                e.occurredAt());
    }

    // --- automations (ROADMAP 8.5). Names and notes are user text: not recorded.

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(AutomationCreated e) {
        tenantScoped(e.organizationId(), AuditEventType.AUTOMATION_CREATED, e.automationId(), meta("projectId",
                e.projectId(), "trigger", e.trigger(), "action", e.action()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(AutomationEnabled e) {
        tenantScoped(e.organizationId(), AuditEventType.AUTOMATION_ENABLED, e.automationId(),
                meta("projectId", e.projectId()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(AutomationDisabled e) {
        tenantScoped(e.organizationId(), AuditEventType.AUTOMATION_DISABLED, e.automationId(),
                meta("projectId", e.projectId()), e.occurredAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(AutomationRan e) {
        Map<String, Object> metadata = meta("projectId", e.projectId(), "eventId", e.eventId(), "outcome",
                e.outcome());
        if (e.reason() != null) {
            metadata.put("reason", e.reason());
        }
        if (e.incidentId() != null) {
            metadata.put("incidentId", e.incidentId());
        }
        tenantScoped(e.organizationId(), AuditEventType.AUTOMATION_RAN, e.automationId(), metadata, e.occurredAt());
    }

    // --- helpers

    /**
     * Account-security events belong to no organization (ROADMAP 4.4/4.5). Actor: the
     * caller when authenticated, else the account itself (reset link, refresh, logout).
     */
    private void platform(AuditEventType type, UUID userId, Map<String, Object> metadata, Instant occurredAt) {
        UUID actor = CurrentPrincipalHolder.get().map(AuthenticatedPrincipal::userId).orElse(userId);
        repository.append(AuditEvent.record(null, actor, type, userId, JSON.writeValueAsString(metadata), occurredAt));
    }

    private void tenantScoped(UUID eventTenant, AuditEventType type, UUID resourceId, Map<String, Object> metadata,
                              Instant occurredAt) {
        repository.append(AuditEvent.record(tenant(eventTenant, type), actor(), type, resourceId,
                JSON.writeValueAsString(metadata), occurredAt));
    }

    static UUID tenant(UUID fromEvent, AuditEventType type) {
        Optional<UUID> fromRequest = TenantContext.current();
        if (fromEvent != null) {
            if (fromRequest.isPresent() && !fromRequest.get().equals(fromEvent)) {
                throw new IllegalStateException(type + " for tenant " + fromEvent + " inside a request of tenant "
                        + fromRequest.get() + " (ADR-022/024)");
            }
            return fromEvent;
        }
        return fromRequest.orElseThrow(() -> new IllegalStateException(
                type + " is tenant-scoped but no tenant is known for this request (ADR-024)"));
    }

    private static UUID actor() {
        return CurrentPrincipalHolder.get().map(AuthenticatedPrincipal::userId).orElse(null);
    }

    private static Map<String, Object> meta(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }
}
