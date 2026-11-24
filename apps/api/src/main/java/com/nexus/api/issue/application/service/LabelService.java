package com.nexus.api.issue.application.service;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.Label;
import com.nexus.api.issue.domain.repository.LabelRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Labels (ROADMAP 2.5, ADR-016): project managers curate a project's label
 * set; anyone who can see an issue applies/removes labels on it. Applying is
 * idempotent set membership, so concurrent label changes never conflict.
 */
@Service
public class LabelService {

    private final ProjectAccessService projectAccessService;
    private final IssueAccessService issueAccessService;
    private final LabelRepository labelRepository;

    public LabelService(ProjectAccessService projectAccessService, IssueAccessService issueAccessService,
                        LabelRepository labelRepository) {
        this.projectAccessService = projectAccessService;
        this.issueAccessService = issueAccessService;
        this.labelRepository = labelRepository;
    }

    @Transactional(readOnly = true)
    public List<Label> list(UUID projectId, UUID callerId) {
        projectAccessService.getForMember(projectId, callerId);
        return labelRepository.findByProject(projectId);
    }

    @Transactional
    public Label create(UUID projectId, UUID callerId, String name, String color) {
        projectAccessService.requireManage(projectId, callerId);
        projectAccessService.requireActive(projectId);
        return labelRepository.save(Label.create(projectId, name, color));
    }

    @Transactional
    public Label update(UUID projectId, UUID labelId, UUID callerId, String name, String color) {
        projectAccessService.requireManage(projectId, callerId);
        projectAccessService.requireActive(projectId);
        Label label = labelOf(projectId, labelId);
        label.update(name, color);
        return labelRepository.save(label);
    }

    @Transactional
    public void delete(UUID projectId, UUID labelId, UUID callerId) {
        projectAccessService.requireManage(projectId, callerId);
        projectAccessService.requireActive(projectId);
        labelRepository.delete(labelOf(projectId, labelId));
    }

    @Transactional
    public void attach(UUID issueId, UUID labelId, UUID callerId) {
        Issue issue = issueAccessService.getForWrite(issueId, callerId);
        labelOf(issue.projectId(), labelId);
        labelRepository.attach(issueId, labelId);
    }

    @Transactional
    public void detach(UUID issueId, UUID labelId, UUID callerId) {
        Issue issue = issueAccessService.getForWrite(issueId, callerId);
        labelOf(issue.projectId(), labelId);
        labelRepository.detach(issueId, labelId);
    }

    /** The label must belong to THIS project: a label id from another project is a plain 404. */
    private Label labelOf(UUID projectId, UUID labelId) {
        return labelRepository.findById(labelId)
                .filter(l -> l.projectId().equals(projectId))
                .orElseThrow(LabelNotFoundException::new);
    }
}
