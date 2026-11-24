package com.nexus.api.issue.application.query;

import com.nexus.api.identity.application.query.UserDirectory;
import com.nexus.api.identity.application.query.UserSummary;
import com.nexus.api.issue.application.service.IssueAccessService;
import com.nexus.api.issue.domain.model.IssueComment;
import com.nexus.api.issue.domain.repository.CommentRepository;
import com.nexus.api.shared.application.pagination.Pagination;
import com.nexus.api.shared.application.pagination.Slice;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@code GET /issues/{id}/comments}: oldest first, keyset-paginated; authors batch-loaded (no N+1). */
@Service
public class ListCommentsQuery {

    private final IssueAccessService issueAccessService;
    private final CommentRepository commentRepository;
    private final UserDirectory userDirectory;

    public ListCommentsQuery(IssueAccessService issueAccessService, CommentRepository commentRepository,
                             UserDirectory userDirectory) {
        this.issueAccessService = issueAccessService;
        this.commentRepository = commentRepository;
        this.userDirectory = userDirectory;
    }

    @Transactional(readOnly = true)
    public Slice<CommentView> list(UUID issueId, UUID callerId, Integer requestedLimit, String cursor) {
        issueAccessService.getForMember(issueId, callerId);
        int limit = Pagination.limit(requestedLimit);
        String fingerprint = Pagination.fingerprint("comments", issueId);
        Keyset after = Pagination.decode(cursor, fingerprint);
        Slice<IssueComment> page = Pagination.slice(commentRepository.findPage(issueId, after, limit + 1), limit,
                c -> new Keyset(c.createdAt(), c.id()), fingerprint);
        Map<UUID, UserSummary> authors = userDirectory.summariesOf(
                page.items().stream().map(IssueComment::authorId).distinct().toList());
        return new Slice<>(page.items().stream().map(c -> {
            UserSummary author = authors.get(c.authorId());
            return new CommentView(c.id(), c.authorId(), author == null ? null : author.displayName(), c.body(),
                    c.createdAt(), c.updatedAt(), c.version());
        }).toList(), page.nextCursor());
    }
}
