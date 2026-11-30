package com.nexus.api.project.application.query;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The active projects of ONE organization that ONE caller can see.
 *
 * @param complete false when there are more than {@link VisibleProjectsQuery#MAX_PROJECTS}: totals
 *                 over this list are then partial, and must be presented as such
 */
public record VisibleProjects(List<VisibleProject> projects, boolean complete) {

    public List<UUID> ids() {
        return projects.stream().map(VisibleProject::id).toList();
    }

    public Map<UUID, VisibleProject> byId() {
        return projects.stream().collect(Collectors.toMap(VisibleProject::id, Function.identity()));
    }
}
