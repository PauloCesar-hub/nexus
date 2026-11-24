package com.nexus.api.issue.domain.model;

import static com.nexus.api.issue.domain.model.IssueStatus.BACKLOG;
import static com.nexus.api.issue.domain.model.IssueStatus.CANCELLED;
import static com.nexus.api.issue.domain.model.IssueStatus.DONE;
import static com.nexus.api.issue.domain.model.IssueStatus.IN_PROGRESS;
import static com.nexus.api.issue.domain.model.IssueStatus.IN_REVIEW;
import static com.nexus.api.issue.domain.model.IssueStatus.TODO;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The issue workflow (ROADMAP 2.4, ADR-015, approved by the owner):
 *
 * <pre>
 *   BACKLOG     -> TODO, IN_PROGRESS, CANCELLED
 *   TODO        -> BACKLOG, IN_PROGRESS, CANCELLED
 *   IN_PROGRESS -> TODO, IN_REVIEW, DONE, CANCELLED      (review is optional)
 *   IN_REVIEW   -> IN_PROGRESS, DONE, CANCELLED          (changes requested / approved)
 *   DONE        -> TODO, IN_PROGRESS                     (reopen)
 *   CANCELLED   -> BACKLOG                               (restore)
 * </pre>
 *
 * Staying in the same status is not a transition. This class is the single
 * extension point for per-project workflows later: only the source of the
 * table would change, not its callers.
 */
public final class IssueStatusTransitions {

    private static final Map<IssueStatus, Set<IssueStatus>> ALLOWED = new EnumMap<>(Map.of(
            BACKLOG, EnumSet.of(TODO, IN_PROGRESS, CANCELLED),
            TODO, EnumSet.of(BACKLOG, IN_PROGRESS, CANCELLED),
            IN_PROGRESS, EnumSet.of(TODO, IN_REVIEW, DONE, CANCELLED),
            IN_REVIEW, EnumSet.of(IN_PROGRESS, DONE, CANCELLED),
            DONE, EnumSet.of(TODO, IN_PROGRESS),
            CANCELLED, EnumSet.of(BACKLOG)));

    private IssueStatusTransitions() {
    }

    /** Ordered by declaration, so the API lists them in a stable order. */
    public static Set<IssueStatus> allowedFrom(IssueStatus from) {
        return EnumSet.copyOf(ALLOWED.get(from));
    }

    public static boolean isAllowed(IssueStatus from, IssueStatus to) {
        return ALLOWED.get(from).contains(to);
    }

    /** @throws InvalidStatusTransitionException with the allowed targets */
    public static void check(IssueStatus from, IssueStatus to) {
        if (!isAllowed(from, to)) {
            throw new InvalidStatusTransitionException(from, allowedFrom(from));
        }
    }
}
