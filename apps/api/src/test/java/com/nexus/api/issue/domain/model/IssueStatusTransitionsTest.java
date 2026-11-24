package com.nexus.api.issue.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * All 36 (from, to) pairs against the table the owner approved (ADR-015),
 * written independently of the implementation's data structure.
 */
class IssueStatusTransitionsTest {

    private static final String APPROVED = """
            BACKLOG     -> TODO IN_PROGRESS CANCELLED
            TODO        -> BACKLOG IN_PROGRESS CANCELLED
            IN_PROGRESS -> TODO IN_REVIEW DONE CANCELLED
            IN_REVIEW   -> IN_PROGRESS DONE CANCELLED
            DONE        -> TODO IN_PROGRESS
            CANCELLED   -> BACKLOG
            """;

    @Test
    void everyPairMatchesTheApprovedTable() {
        List<String> mismatches = new ArrayList<>();
        int checked = 0;
        for (IssueStatus from : IssueStatus.values()) {
            for (IssueStatus to : IssueStatus.values()) {
                boolean expected = approved(from, to);
                if (IssueStatusTransitions.isAllowed(from, to) != expected) {
                    mismatches.add(from + "->" + to + " expected " + expected);
                }
                checked++;
            }
        }
        assertThat(checked).isEqualTo(36);
        assertThat(mismatches).isEmpty();
    }

    @Test
    void staysAreNotTransitions() {
        for (IssueStatus s : IssueStatus.values()) {
            assertThat(IssueStatusTransitions.isAllowed(s, s)).as(s.name()).isFalse();
        }
    }

    @Test
    void everyStatusIsReachableAndHasAWayOut() {
        for (IssueStatus s : IssueStatus.values()) {
            assertThat(IssueStatusTransitions.allowedFrom(s)).as("exits of %s", s).isNotEmpty();
            assertThat(java.util.Arrays.stream(IssueStatus.values())
                    .anyMatch(other -> IssueStatusTransitions.isAllowed(other, s))).as("entries of %s", s).isTrue();
        }
    }

    @Test
    void rejectionCarriesTheLegalTargetsInStableOrder() {
        assertThatThrownBy(() -> IssueStatusTransitions.check(IssueStatus.BACKLOG, IssueStatus.DONE))
                .isInstanceOfSatisfying(InvalidStatusTransitionException.class, ex -> {
                    assertThat(ex.current()).isEqualTo(IssueStatus.BACKLOG);
                    assertThat(ex.allowed()).containsExactly("TODO", "IN_PROGRESS", "CANCELLED");
                });
    }

    private static boolean approved(IssueStatus from, IssueStatus to) {
        for (String line : APPROVED.strip().split("\n")) {
            String[] parts = line.split("->");
            if (parts[0].trim().equals(from.name())) {
                return List.of(parts[1].trim().split("\\s+")).contains(to.name());
            }
        }
        throw new IllegalStateException("missing row " + from);
    }
}
