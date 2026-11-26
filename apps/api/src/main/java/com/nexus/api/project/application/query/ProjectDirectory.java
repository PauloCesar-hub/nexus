package com.nexus.api.project.application.query;

import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.repository.ProjectMemberRepository;
import com.nexus.api.project.domain.repository.ProjectRepository;
import java.util.List;
import java.util.Optional;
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
    private final ProjectRepository projects;

    public ProjectDirectory(ProjectMemberRepository members, ProjectRepository projects) {
        this.members = members;
        this.projects = projects;
    }

    /** The organization (tenant) a project belongs to; empty if there is no such project. */
    @Transactional(readOnly = true)
    public Optional<UUID> organizationIdOf(UUID projectId) {
        return projects.findById(projectId).map(Project::organizationId);
    }

    /** People explicitly added to the project (project_members). */
    @Transactional(readOnly = true)
    public List<UUID> explicitMemberIds(UUID projectId) {
        return members.userIdsOf(projectId);
    }
}
