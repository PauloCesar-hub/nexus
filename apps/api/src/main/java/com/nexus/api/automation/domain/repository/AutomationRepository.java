package com.nexus.api.automation.domain.repository;

import com.nexus.api.automation.domain.model.Automation;
import com.nexus.api.automation.domain.model.AutomationRun;
import com.nexus.api.automation.domain.model.AutomationTrigger;
import com.nexus.api.automation.domain.model.RunOutcome;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AutomationRepository {

    Automation save(Automation automation);

    Optional<Automation> findById(UUID id);

    /** Enabled automations of the project for this trigger (idx_automations_project_trigger). */
    List<Automation> findEnabled(UUID projectId, AutomationTrigger trigger);

    /** Newest first. Bounded: {@code AutomationService.MAX_PER_PROJECT}. */
    List<Automation> findByProject(UUID projectId);

    long countByProject(UUID projectId);

    /**
     * Claims the run of {@code automationId} for {@code eventId}: {@code INSERT ... ON CONFLICT DO NOTHING}
     * on uq_automation_runs_automation_event. False = it already ran for this event: do NOT act again.
     */
    boolean claimRun(UUID runId, UUID automationId, UUID eventId, Instant now);

    void finishRun(UUID runId, RunOutcome outcome, String reason, UUID incidentId);

    /** Newest first, keyset on (occurred_at, id). */
    List<AutomationRun> runs(UUID automationId, Keyset after, int fetchSize);
}
