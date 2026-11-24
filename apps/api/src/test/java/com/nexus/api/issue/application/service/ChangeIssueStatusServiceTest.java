package com.nexus.api.issue.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nexus.api.issue.application.command.ChangeIssueStatusCommand;
import com.nexus.api.issue.application.event.IssueStatusChanged;
import com.nexus.api.issue.domain.model.InvalidStatusTransitionException;
import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssueStatus;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.shared.domain.DomainValidationException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class ChangeIssueStatusServiceTest {

    @Mock
    private IssueRepository issueRepository;

    @Mock
    private IssueAccessService issueAccessService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private ChangeIssueStatusService service() {
        return new ChangeIssueStatusService(issueRepository, issueAccessService, eventPublisher);
    }

    @Test
    void changesStatusAndReturnsNextVersionWhenExpectedVersionMatches() {
        UUID issueId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(issueAccessService.getForWrite(issueId, userId)).thenReturn(issueAt(5L, IssueStatus.BACKLOG));
        when(issueRepository.updateStatusIfVersionMatches(issueId, IssueStatus.IN_PROGRESS, 5L)).thenReturn(true);

        var result = service().handle(new ChangeIssueStatusCommand(issueId, "in_progress", 5L, userId));

        assertThat(result.status()).isEqualTo("IN_PROGRESS");
        assertThat(result.version()).isEqualTo(6L);
        verify(eventPublisher).publishEvent(any(IssueStatusChanged.class));
    }

    @Test
    void staleVersionIsAConflictBeforeTouchingTheRow() {
        UUID issueId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(issueAccessService.getForWrite(issueId, userId)).thenReturn(issueAt(6L, IssueStatus.BACKLOG));

        assertThatThrownBy(() -> service().handle(new ChangeIssueStatusCommand(issueId, "TODO", 5L, userId)))
                .isInstanceOfSatisfying(IssueVersionConflictException.class,
                        ex -> assertThat(ex.currentVersion()).isEqualTo(6L));
        verify(issueRepository, never()).updateStatusIfVersionMatches(any(), any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void reportsConflictWithTheRealCurrentVersionWhenSomeoneWinsBetweenReadAndWrite() {
        UUID issueId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(issueAccessService.getForWrite(issueId, userId)).thenReturn(issueAt(5L, IssueStatus.BACKLOG));
        when(issueRepository.updateStatusIfVersionMatches(issueId, IssueStatus.TODO, 5L)).thenReturn(false);
        when(issueRepository.findById(issueId)).thenReturn(Optional.of(issueAt(6L, IssueStatus.IN_PROGRESS)));

        assertThatThrownBy(() -> service().handle(new ChangeIssueStatusCommand(issueId, "TODO", 5L, userId)))
                .isInstanceOfSatisfying(IssueVersionConflictException.class,
                        ex -> assertThat(ex.currentVersion()).isEqualTo(6L));
        // any(Object.class) targets publishEvent(Object); plain any() would bind to
        // publishEvent(ApplicationEvent), which is never called, so never() would pass vacuously.
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void forbiddenTransitionIsRejectedBeforeTouchingTheRow() {
        UUID issueId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(issueAccessService.getForWrite(issueId, userId)).thenReturn(issueAt(5L, IssueStatus.BACKLOG));

        assertThatThrownBy(() -> service().handle(new ChangeIssueStatusCommand(issueId, "DONE", 5L, userId)))
                .isInstanceOf(InvalidStatusTransitionException.class);
        verify(issueRepository, never()).updateStatusIfVersionMatches(any(), any(), org.mockito.ArgumentMatchers.anyLong());
    }

    private static Issue issueAt(long version, IssueStatus status) {
        Issue issue = Issue.create(UUID.randomUUID(), 1, "T", null, null, UUID.randomUUID());
        ReflectionTestUtils.setField(issue, "version", version);
        ReflectionTestUtils.setField(issue, "status", status);
        return issue;
    }

    @Test
    void doesNotTouchTheRowWhenTheTenantCheckFails() {
        UUID issueId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        when(issueAccessService.getForWrite(issueId, outsiderId)).thenThrow(new IssueAccessDeniedException());

        assertThatThrownBy(() -> service().handle(new ChangeIssueStatusCommand(issueId, "DONE", 0L, outsiderId)))
                .isInstanceOf(IssueAccessDeniedException.class);
        verify(issueRepository, never()).updateStatusIfVersionMatches(any(), any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void rejectsAnInvalidStatusBeforeTouchingTheRow() {
        UUID issueId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        assertThatThrownBy(() -> service().handle(new ChangeIssueStatusCommand(issueId, "FINISHED", 0L, userId)))
                .isInstanceOf(DomainValidationException.class)
                .hasMessageContaining("Status must be one of");
        verify(issueRepository, never()).updateStatusIfVersionMatches(any(), any(), org.mockito.ArgumentMatchers.anyLong());
    }
}
