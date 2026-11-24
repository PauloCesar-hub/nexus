package com.nexus.api.notification.application.service;

import com.nexus.api.issue.application.event.IssueAssigned;
import com.nexus.api.issue.application.event.IssueCreated;
import com.nexus.api.issue.application.event.IssueStatusChanged;
import com.nexus.api.issue.application.query.IssueDirectory;
import com.nexus.api.issue.application.query.IssueFacts;
import com.nexus.api.notification.domain.model.Notification;
import com.nexus.api.notification.domain.model.NotificationType;
import com.nexus.api.notification.domain.repository.NotificationRepository;
import com.nexus.api.organization.application.event.MemberRemovedFromOrganization;
import com.nexus.api.project.application.query.ProjectDirectory;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.shared.application.event.IntegrationEvent;
import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import com.nexus.api.shared.application.realtime.RealtimePublisher;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import com.nexus.api.shared.security.TenantContext;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns issue events into in-app notifications (ROADMAP 5.4, ADR-029).
 *
 * <ul>
 *   <li>Assigned: the new assignee. Status changed: assignee and creator.
 *       Created: the people explicitly added to the project.</li>
 *   <li>Never the person who did it (the event's actor).</li>
 *   <li>Access is checked AT DELIVERY: someone who can no longer see the
 *       project gets nothing (delivery may be late, ADR-025).</li>
 *   <li>Leaving an organization deletes that person's notifications from it.</li>
 * </ul>
 * Runs from RabbitMQ when messaging is enabled, else from the outbox relay;
 * duplicates are skipped by processed_events (ADR-028), with
 * uq_notifications_event_recipient as a safety net.
 */
@Component
public class NotificationConsumer implements IntegrationEventConsumer {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final NotificationRepository notifications;
    private final IssueDirectory issues;
    private final ProjectDirectory projects;
    private final ProjectAccessService projectAccess;
    private final RealtimePublisher realtime;

    public NotificationConsumer(NotificationRepository notifications, IssueDirectory issues,
                                ProjectDirectory projects, ProjectAccessService projectAccess,
                                RealtimePublisher realtime) {
        this.notifications = notifications;
        this.issues = issues;
        this.projects = projects;
        this.projectAccess = projectAccess;
        this.realtime = realtime;
    }

    @Override
    public Set<Class<? extends IntegrationEvent>> consumes() {
        return Set.of(IssueCreated.class, IssueAssigned.class, IssueStatusChanged.class,
                MemberRemovedFromOrganization.class);
    }

    @Override
    public void consume(IntegrationEvent event, UUID eventId) {
        switch (event) {
            case IssueAssigned e -> {
                if (e.newAssignee() != null) {
                    notify(eventId, e, e.issueId(), NotificationType.ISSUE_ASSIGNED, e.changedBy(),
                            Set.of(e.newAssignee()), Map.of());
                }
            }
            case IssueStatusChanged e -> issues.factsOf(e.issueId()).ifPresent(f -> notify(eventId, e, e.issueId(),
                    NotificationType.ISSUE_STATUS_CHANGED, e.changedBy(), people(f.assigneeId(), f.creatorId()),
                    Map.of("from", e.oldStatus(), "to", e.newStatus())));
            case IssueCreated e -> issues.factsOf(e.issueId()).ifPresent(f -> notify(eventId, e, e.issueId(),
                    NotificationType.ISSUE_CREATED, f.creatorId(), projects.explicitMemberIds(f.projectId()), Map.of()));
            case MemberRemovedFromOrganization e ->
                    notifications.deleteForRecipientInTenant(e.userId(), e.organizationId());
            default -> throw new IllegalArgumentException("unexpected event " + event.getClass());
        }
    }

    private void notify(UUID eventId, IntegrationEvent event, UUID issueId, NotificationType type, UUID actor,
                        Collection<UUID> candidates, Map<String, Object> data) {
        Optional<IssueFacts> facts = issues.factsOf(issueId);
        if (facts.isEmpty()) {
            return;   // trashed or gone by delivery time
        }
        UUID tenant = TenantContext.current()
                .orElseThrow(() -> new IllegalStateException("no tenant replayed for event " + eventId));
        UUID doer = actor != null ? actor
                : CurrentPrincipalHolder.get().map(AuthenticatedPrincipal::userId).orElse(null);
        for (UUID recipient : new LinkedHashSet<>(candidates)) {
            if (recipient == null || recipient.equals(doer)) {
                continue;
            }
            if (!projectAccess.canSee(facts.get().projectId(), recipient)) {
                continue;   // lost access since the event: no leak through a late notification
            }
            Notification created = Notification.of(recipient, tenant, type, issueId, facts.get().projectId(),
                    doer, eventId, JSON.writeValueAsString(data), event.occurredAt());
            if (notifications.addIfAbsent(created)) {
                // Push to the recipient's open sessions after commit (ADR-031); the list stays the truth.
                realtime.toUserNotifications(recipient, Map.of("notificationId", created.id().toString(),
                        "type", type.name(), "issueId", issueId.toString(), "eventId", eventId.toString()));
            }
        }
    }

    private static Set<UUID> people(UUID... ids) {
        Set<UUID> set = new LinkedHashSet<>();
        for (UUID id : ids) {
            if (id != null) {
                set.add(id);
            }
        }
        return set;
    }
}
