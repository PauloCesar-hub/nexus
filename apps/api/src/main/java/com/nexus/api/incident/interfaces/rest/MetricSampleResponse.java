package com.nexus.api.incident.interfaces.rest;

import com.nexus.api.incident.application.service.SampleOutcome;
import java.util.List;
import java.util.UUID;

/** The rules this sample breached and their incidents ({@code newlyOpened} false = already open). */
public record MetricSampleResponse(List<Triggered> triggered) {

    public record Triggered(UUID alertRuleId, UUID incidentId, String incidentKey, boolean newlyOpened) {
    }

    static MetricSampleResponse from(List<SampleOutcome> outcomes) {
        return new MetricSampleResponse(outcomes.stream().map(o -> new Triggered(o.alertRuleId(), o.incident().id(),
                o.incident().key(), o.newlyOpened())).toList());
    }
}
