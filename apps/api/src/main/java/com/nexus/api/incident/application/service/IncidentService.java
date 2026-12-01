package com.nexus.api.incident.application.service;

import com.nexus.api.deployment.application.service.EnvironmentService;
import com.nexus.api.incident.application.event.IncidentNoteAdded;
import com.nexus.api.incident.application.event.IncidentOpened;
import com.nexus.api.incident.application.event.IncidentStatusChanged;
import com.nexus.api.incident.domain.model.Incident;
import com.nexus.api.incident.domain.model.IncidentSeverity;
import com.nexus.api.incident.domain.model.IncidentStatus;
import com.nexus.api.incident.domain.model.IncidentTransitions;
import com.nexus.api.incident.domain.model.TimelineEntry;
import com.nexus.api.incident.domain.model.TimelineKind;
import com.nexus.api.incident.domain.repository.IncidentRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.application.service.ProjectRef;
import com.nexus.api.shared.application.pagination.Pagination;
import com.nexus.api.shared.application.pagination.Slice;
import com.nexus.api.shared.domain.DomainValidationException;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Incidents (ROADMAP 8.3, ADR-040). Anyone who can see the project reads
 * them; anyone who can WRITE to it (an active project) opens one, moves it
 * and adds notes - incident response must not wait for a manager. Every
 * check starts with project visibility: another tenant's ids are 404.
 */
@Service
public class IncidentService {

    static final int MAX_NOTE = 5000;

    private final ProjectAccessService projects;
    private final EnvironmentService environments;
    private final IncidentRepository incidents;
    private final ApplicationEventPublisher events;

    public IncidentService(ProjectAccessService projects, EnvironmentService environments,
                           IncidentRepository incidents, ApplicationEventPublisher events) {
        this.projects = projects;
        this.environments = environments;
        this.incidents = incidents;
        this.events = events;
    }

    @Transactional
    public Incident open(UUID projectId, UUID callerId, String title, IncidentSeverity severity, UUID environmentId) {
        ProjectRef project = projects.refForWrite(projectId, callerId);
        if (environmentId != null && !environments.belongsTo(project.id(), environmentId)) {
            throw new InvalidEnvironmentException();
        }
        Instant now = Instant.now();
        Incident incident = incidents.insert(Incident.manual(project.organizationId(), project.id(), environmentId,
                incidents.nextNumber(project.organizationId()), title, severity, callerId, now));
        opened(incident, callerId, null, now);
        return incident;
    }

    /**
     * Timeline line + event for a new incident, in the CALLER's transaction (MANDATORY: used by
     * {@link MetricSampleService} for rule-opened ones). Public on purpose: called through the Spring
     * proxy - a package-private method may run on the proxy instance itself, whose fields are null.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void opened(Incident incident, UUID actorId, java.math.BigDecimal metricValue, Instant now) {
        incidents.appendTimeline(incident.id(), new TimelineEntry(UUID.randomUUID(), TimelineKind.OPENED, null,
                IncidentStatus.OPEN, null, metricValue, actorId, now));
        events.publishEvent(new IncidentOpened(incident.organizationId(), incident.projectId(), incident.id(),
                incident.severity().name(), incident.source().name(), now));
    }

    /**
     * SYSTEM path for automations (ADR-042): no caller, no access check - the consumer
     * stays inside the triggering event's tenant and checked the project is active.
     * Runs in the delivery's transaction (MANDATORY). Severity as an enum NAME (R6).
     *
     * <p>While an incident of the same automation and environment is unresolved, a new failure is a
     * NOTE on it, not another incident (ADR-075). The caller holds the project row lock, and so does
     * every status change: an incident cannot be resolved between this check and the commit.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public UUID openForAutomation(UUID organizationId, UUID projectId, UUID environmentId, String title,
                                  String severity, UUID automationId) {
        Instant now = Instant.now();
        java.util.Optional<Incident> unresolved =
                incidents.findUnresolvedByAutomation(projectId, automationId, environmentId);
        if (unresolved.isPresent()) {
            systemNote(unresolved.get(), "It happened again: " + title, now);
            return unresolved.get().id();
        }
        Incident incident = incidents.insert(Incident.fromAutomation(organizationId, projectId, environmentId,
                incidents.nextNumber(organizationId), title, IncidentSeverity.valueOf(severity), automationId, now));
        opened(incident, null, null, now);
        return incident.id();   // an id, never the entity: callers live in other contexts (R6)
    }

    /**
     * SYSTEM path for automations (ADR-042): a note on an incident the triggering event named.
     * @return false if there is no such incident (nothing written)
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public boolean addAutomationNote(UUID projectId, UUID incidentId, String text) {
        java.util.Optional<Incident> incident = incidents.findById(incidentId).filter(i -> i.projectId().equals(projectId));
        if (incident.isEmpty()) {
            return false;
        }
        systemNote(incident.get(), text, Instant.now());
        return true;
    }

    private void systemNote(Incident incident, String text, Instant now) {
        incidents.appendTimeline(incident.id(), new TimelineEntry(UUID.randomUUID(), TimelineKind.NOTE, null, null,
                text, null, null, now));
        events.publishEvent(new IncidentNoteAdded(incident.organizationId(), incident.projectId(), incident.id(), now));
    }

    @Transactional(readOnly = true)
    public IncidentView get(UUID projectId, UUID incidentId, UUID callerId) {
        projects.refForMember(projectId, callerId);
        return view(incidentOf(projectId, incidentId));
    }

    @Transactional(readOnly = true)
    public Slice<Incident> list(UUID projectId, UUID callerId, boolean unresolvedOnly, Integer requestedLimit,
                                String cursor) {
        ProjectRef project = projects.refForMember(projectId, callerId);
        int limit = Pagination.limit(requestedLimit);
        String fingerprint = Pagination.fingerprint("incidents", project.id(), unresolvedOnly);
        Keyset after = Pagination.decode(cursor, fingerprint);
        List<Incident> page = incidents.findPage(project.id(), unresolvedOnly, after, limit + 1);
        return Pagination.slice(page, limit, i -> new Keyset(i.openedAt(), i.id()), fingerprint);
    }

    /**
     * Version first, then the workflow: a stale client is told to reload before
     * being told the move is illegal from a status it has not even seen.
     */
    @Transactional
    public IncidentView changeStatus(UUID projectId, UUID incidentId, UUID callerId, IncidentStatus to,
                                     long expectedVersion) {
        projects.refForWrite(projectId, callerId);
        Incident incident = incidentOf(projectId, incidentId);
        if (incident.version() != expectedVersion) {
            throw new IncidentVersionConflictException(incident.version());
        }
        IncidentStatus from = incident.status();
        IncidentTransitions.check(from, to);
        Instant now = Instant.now();
        if (!incidents.changeStatus(incident.id(), expectedVersion, to, now)) {
            throw new IncidentVersionConflictException(incidentOf(projectId, incidentId).version());
        }
        incidents.appendTimeline(incident.id(), new TimelineEntry(UUID.randomUUID(), TimelineKind.STATUS_CHANGED,
                from, to, null, null, callerId, now));
        events.publishEvent(new IncidentStatusChanged(incident.organizationId(), incident.projectId(), incident.id(),
                from.name(), to.name(), now));
        return view(incidentOf(projectId, incidentId));
    }

    /** Notes are allowed after RESOLVED too: that is where the post-mortem starts. */
    @Transactional
    public TimelineEntry addNote(UUID projectId, UUID incidentId, UUID callerId, String text) {
        projects.refForWrite(projectId, callerId);
        Incident incident = incidentOf(projectId, incidentId);
        if (text == null || text.isBlank() || text.length() > MAX_NOTE) {
            throw new DomainValidationException("A note must be 1-" + MAX_NOTE + " characters.");
        }
        Instant now = Instant.now();
        TimelineEntry entry = new TimelineEntry(UUID.randomUUID(), TimelineKind.NOTE, null, null, text, null,
                callerId, now);   // verbatim: stored and returned as plain text (ADR-016)
        incidents.appendTimeline(incident.id(), entry);
        events.publishEvent(new IncidentNoteAdded(incident.organizationId(), incident.projectId(), incident.id(), now));
        return entry;
    }

    @Transactional(readOnly = true)
    public Slice<TimelineEntry> timeline(UUID projectId, UUID incidentId, UUID callerId, Integer requestedLimit,
                                         String cursor) {
        projects.refForMember(projectId, callerId);
        Incident incident = incidentOf(projectId, incidentId);
        int limit = Pagination.limit(requestedLimit);
        String fingerprint = Pagination.fingerprint("incident-timeline", incident.id());
        Keyset after = Pagination.decode(cursor, fingerprint);
        List<TimelineEntry> page = incidents.timeline(incident.id(), after, limit + 1);
        return Pagination.slice(page, limit, e -> new Keyset(e.occurredAt(), e.id()), fingerprint);
    }

    private static IncidentView view(Incident incident) {
        return new IncidentView(incident, IncidentTransitions.allowedFrom(incident.status()).stream().toList());
    }

    private Incident incidentOf(UUID projectId, UUID incidentId) {
        return incidents.findById(incidentId)
                .filter(i -> i.projectId().equals(projectId))
                .orElseThrow(IncidentNotFoundException::new);
    }
}
