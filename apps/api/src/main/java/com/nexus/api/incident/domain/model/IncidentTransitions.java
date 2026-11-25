package com.nexus.api.incident.domain.model;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * THE incident workflow (ROADMAP 8.3, ADR-040) - the only place that knows it.
 *
 * <pre>
 * OPEN          -> ACKNOWLEDGED | RESOLVED (false alarm)
 * ACKNOWLEDGED  -> INVESTIGATING | MITIGATED | RESOLVED
 * INVESTIGATING -> MITIGATED | RESOLVED
 * MITIGATED     -> INVESTIGATING (it came back) | RESOLVED
 * RESOLVED      -> (final: a recurrence is a NEW incident, with its own timeline)
 * </pre>
 * Acknowledging is never skipped on the way to work: "someone owns this" is
 * the first thing a responder must say. Resolving from OPEN is allowed for
 * false alarms - the timeline shows it was never acknowledged.
 */
public final class IncidentTransitions {

    private static final Map<IncidentStatus, Set<IncidentStatus>> ALLOWED = new EnumMap<>(IncidentStatus.class);

    static {
        ALLOWED.put(IncidentStatus.OPEN, EnumSet.of(IncidentStatus.ACKNOWLEDGED, IncidentStatus.RESOLVED));
        ALLOWED.put(IncidentStatus.ACKNOWLEDGED, EnumSet.of(IncidentStatus.INVESTIGATING, IncidentStatus.MITIGATED,
                IncidentStatus.RESOLVED));
        ALLOWED.put(IncidentStatus.INVESTIGATING, EnumSet.of(IncidentStatus.MITIGATED, IncidentStatus.RESOLVED));
        ALLOWED.put(IncidentStatus.MITIGATED, EnumSet.of(IncidentStatus.INVESTIGATING, IncidentStatus.RESOLVED));
        ALLOWED.put(IncidentStatus.RESOLVED, EnumSet.noneOf(IncidentStatus.class));
    }

    private IncidentTransitions() {
    }

    public static Set<IncidentStatus> allowedFrom(IncidentStatus from) {
        return EnumSet.copyOf(ALLOWED.get(from));   // a copy: callers cannot edit the workflow
    }

    /** @throws InvalidIncidentTransitionException naming where it CAN go */
    public static void check(IncidentStatus from, IncidentStatus to) {
        if (!ALLOWED.get(from).contains(to)) {
            throw new InvalidIncidentTransitionException(from, allowedFrom(from));
        }
    }
}
