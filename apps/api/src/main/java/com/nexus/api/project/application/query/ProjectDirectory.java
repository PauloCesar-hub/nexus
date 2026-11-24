package com.nexus.api.project.application.query;

import com.nexus.api.project.domain.repository.ProjectMemberRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Project facts for SYSTEM consumers (ADR-029). No caller, no visibility
 * check - callers check access per person they act for.
 */
@Service
public class ProjectDirectory {

    private final ProjectMemberRepository members;

    public ProjectDirectory(ProjectMemberRepository members) {
        this.members = members;
    }

    /** People explicitly added to the project (project_members). */
    @Transactional(readOnly = true)
    public List<UUID> explicitMemberIds(UUID projectId) {
        return members.userIdsOf(projectId);
    }
}
