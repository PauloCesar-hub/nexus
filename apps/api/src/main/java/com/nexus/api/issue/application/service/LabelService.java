package com.nexus.api.issue.application.service;

import com.nexus.api.issue.application.event.IssueLabelAdded;
import com.nexus.api.issue.application.event.IssueLabelRemoved;
import com.nexus.api.issue.application.event.LabelCreated;
import com.nexus.api.issue.application.event.LabelDeleted;
import com.nexus.api.issue.application.event.LabelUpdated;
import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.Label;
import com.nexus.api.issue.domain.repository.LabelRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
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
    private final ApplicationEventPublisher eventPublisher;

    public LabelService(ProjectAccessService projectAccessService, IssueAccessService issueAccessService,
                        LabelRepository labelRepository, ApplicationEventPublisher eventPublisher) {
        this.projectAccessService = projectAccessService;
        this.issueAccessService = issueAccessService;
        this.labelRepository = labelRepository;
        this.eventPublisher = eventPublisher;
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
        Label saved = labelRepository.save(Label.create(projectId, name, color));
        eventPublisher.publishEvent(new LabelCreated(projectId, saved.id(), Instant.now()));
        return saved;
    }

    @Transactional
    public Label update(UUID projectId, UUID labelId, UUID callerId, String name, String color) {
        projectAccessService.requireManage(projectId, callerId);
        projectAccessService.requireActive(projectId);
        Label label = labelOf(projectId, labelId);
        label.update(name, color);
        Label saved = labelRepository.save(label);
        eventPublisher.publishEvent(new LabelUpdated(projectId, labelId, Instant.now()));
        return saved;
    }

    @Transactional
    public void delete(UUID projectId, UUID labelId, UUID callerId) {
        projectAccessService.requireManage(projectId, callerId);
        projectAccessService.requireActive(projectId);
        labelRepository.delete(labelOf(projectId, labelId));
        eventPublisher.publishEvent(new LabelDeleted(projectId, labelId, Instant.now()));
    }

    @Transactional
    public void attach(UUID issueId, UUID labelId, UUID callerId) {
        Issue issue = issueAccessService.getForWrite(issueId, callerId);
        labelOf(issue.projectId(), labelId);
        if (labelRepository.attach(issueId, labelId)) {   // idempotent: audit only a real change
            eventPublisher.publishEvent(new IssueLabelAdded(issueId, labelId, Instant.now()));
        }
    }

    @Transactional
    public void detach(UUID issueId, UUID labelId, UUID callerId) {
        Issue issue = issueAccessService.getForWrite(issueId, callerId);
        labelOf(issue.projectId(), labelId);
        if (labelRepository.detach(issueId, labelId)) {
            eventPublisher.publishEvent(new IssueLabelRemoved(issueId, labelId, Instant.now()));
        }
    }

    /** The label must belong to THIS project: a label id from another project is a plain 404. */
    private Label labelOf(UUID projectId, UUID labelId) {
        return labelRepository.findById(labelId)
                .filter(l -> l.projectId().equals(projectId))
                .orElseThrow(LabelNotFoundException::new);
    }
}
