package com.nexus.api.incident.domain.repository;

import com.nexus.api.incident.domain.model.Incident;
import com.nexus.api.incident.domain.model.IncidentStatus;
import com.nexus.api.incident.domain.model.TimelineEntry;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IncidentRepository {

    /** Atomic {@code INSERT ... ON CONFLICT DO UPDATE ... RETURNING}: the next INCIDENT-n of the organization (ADR-018). */
    long nextNumber(UUID organizationId);

    /** Inserts and flushes. */
    Incident insert(Incident incident);

    Optional<Incident> findById(UUID id);

    /** The rule's unresolved incident, if any (at most one: uq_incidents_unresolved_rule). */
    Optional<Incident> findUnresolvedByRule(UUID alertRuleId);

    /**
     * THE only way an incident's status changes: {@code UPDATE ... WHERE id = ? AND version = ?}
     * (ADR-002), stamping acknowledged/mitigated/resolved times. The caller checked the transition.
     *
     * @return false if the version moved on (someone else changed it first)
     */
    boolean changeStatus(UUID id, long expectedVersion, IncidentStatus to, Instant now);

    /** The unresolved incident of this alert in this organization, if any (uq_incidents_unresolved_alert). */
    Optional<Incident> findUnresolvedByAlert(UUID organizationId, String fingerprint);

    /**
     * The newest unresolved incident this automation opened for this environment, if any (ADR-075).
     * There may be older ones, so no unique index backs this: call it with the project row locked.
     */
    Optional<Incident> findUnresolvedByAutomation(UUID projectId, UUID automationId, UUID environmentId);

    void appendTimeline(UUID incidentId, TimelineEntry entry);

    /** Oldest first, keyset on (occurred_at, id). */
    List<TimelineEntry> timeline(UUID incidentId, Keyset after, int fetchSize);

    /** Newest first, keyset on (opened_at, id); {@code unresolvedOnly} uses its own partial index. */
    List<Incident> findPage(UUID projectId, boolean unresolvedOnly, Keyset after, int fetchSize);
}
