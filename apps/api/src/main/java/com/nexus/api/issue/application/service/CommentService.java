package com.nexus.api.issue.application.service;

import com.nexus.api.issue.application.event.CommentAdded;
import com.nexus.api.issue.application.event.CommentDeleted;
import com.nexus.api.issue.application.event.CommentEdited;
import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssueComment;
import com.nexus.api.issue.domain.repository.CommentRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Comments (ROADMAP 2.5, ADR-016): anyone who can see the issue reads and
 * writes comments; only the AUTHOR edits (version-checked, ADR-002); the
 * author or a project manager (moderation) deletes.
 */
@Service
public class CommentService {

    private final IssueAccessService issueAccessService;
    private final ProjectAccessService projectAccessService;
    private final CommentRepository commentRepository;
    private final ApplicationEventPublisher eventPublisher;

    public CommentService(IssueAccessService issueAccessService, ProjectAccessService projectAccessService,
                          CommentRepository commentRepository, ApplicationEventPublisher eventPublisher) {
        this.issueAccessService = issueAccessService;
        this.projectAccessService = projectAccessService;
        this.commentRepository = commentRepository;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public IssueComment add(UUID issueId, UUID callerId, String body) {
        issueAccessService.getForWrite(issueId, callerId);
        IssueComment saved = commentRepository.save(IssueComment.write(issueId, callerId, body));
        eventPublisher.publishEvent(new CommentAdded(issueId, saved.id(), callerId, Instant.now()));
        return saved;
    }

    @Transactional
    public long edit(UUID issueId, UUID commentId, UUID callerId, String body, long expectedVersion) {
        IssueComment comment = visibleComment(issueId, commentId, callerId);
        if (!comment.authorId().equals(callerId)) {
            throw new CommentForbiddenException("Only the author can edit a comment.");
        }
        String validBody = IssueComment.validBody(body);
        if (comment.version() != expectedVersion) {
            throw new CommentVersionConflictException(comment.version());
        }
        if (!commentRepository.updateBodyIfVersionMatches(commentId, validBody, expectedVersion)) {
            throw new CommentVersionConflictException(
                    commentRepository.findById(commentId).map(IssueComment::version).orElse(expectedVersion));
        }
        eventPublisher.publishEvent(new CommentEdited(issueId, commentId, Instant.now()));
        return expectedVersion + 1;
    }

    @Transactional
    public void delete(UUID issueId, UUID commentId, UUID callerId) {
        IssueComment comment = visibleComment(issueId, commentId, callerId);
        if (!comment.authorId().equals(callerId)) {
            Issue issue = issueAccessService.getForWrite(issueId, callerId);
            if (!projectAccessService.canManage(issue.projectId(), callerId)) {
                throw new CommentForbiddenException("Only the author or a project manager can delete a comment.");
            }
        }
        commentRepository.delete(comment);
        eventPublisher.publishEvent(new CommentDeleted(issueId, commentId, Instant.now()));
    }

    /**
     * Issue visible (404), its project not archived (409, ADR-017 - comment edits
     * and deletes are content writes), and the comment belongs to THAT issue.
     */
    private IssueComment visibleComment(UUID issueId, UUID commentId, UUID callerId) {
        issueAccessService.getForWrite(issueId, callerId);
        return commentRepository.findById(commentId)
                .filter(c -> c.issueId().equals(issueId))
                .orElseThrow(CommentNotFoundException::new);
    }
}
