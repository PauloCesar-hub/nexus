package com.nexus.api.issue.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.nexus.api.issue.application.command.CreateIssueCommand;
import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.project.application.service.ProjectAccessDeniedException;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.application.service.ProjectIssueKeys;
import com.nexus.api.project.application.service.ProjectRef;
import com.nexus.api.shared.domain.DomainValidationException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class CreateIssueServiceTest {

    @Mock
    private IssueRepository issueRepository;

    @Mock
    private ProjectAccessService projectAccessService;

    @Mock
    private ProjectIssueKeys projectIssueKeys;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Test
    void createsIssueDefaultingToBacklogAndMediumPriority() {
        UUID projectId = UUID.randomUUID();
        UUID creatorId = UUID.randomUUID();
        when(projectAccessService.refForWrite(projectId, creatorId)).thenReturn(ref(projectId));
        when(issueRepository.save(any(Issue.class))).thenAnswer(inv -> inv.getArgument(0));
        when(projectIssueKeys.takeNextNumber(projectId)).thenReturn(7);

        var service = new CreateIssueService(issueRepository, projectAccessService, projectIssueKeys, eventPublisher);

        var result = service.handle(new CreateIssueCommand(projectId, "Fix the thing", null, null, creatorId));

        assertThat(result.number()).isEqualTo(7);
        assertThat(result.key()).isEqualTo("PRJ-7");
        assertThat(result.status()).isEqualTo("BACKLOG");
        assertThat(result.priority()).isEqualTo("MEDIUM");
        assertThat(result.version()).isEqualTo(0L);
    }

    @Test
    void rejectsWhenCallerCannotAccessTheProject() {
        UUID projectId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        when(projectAccessService.refForWrite(projectId, outsiderId)).thenThrow(new ProjectAccessDeniedException());

        var service = new CreateIssueService(issueRepository, projectAccessService, projectIssueKeys, eventPublisher);

        assertThatThrownBy(() -> service.handle(new CreateIssueCommand(projectId, "Sneaky", null, null, outsiderId)))
                .isInstanceOf(ProjectAccessDeniedException.class);
    }

    @Test
    void rejectsAnInvalidPriorityValue() {
        UUID projectId = UUID.randomUUID();
        UUID creatorId = UUID.randomUUID();
        when(projectAccessService.refForWrite(projectId, creatorId)).thenReturn(ref(projectId));

        var service = new CreateIssueService(issueRepository, projectAccessService, projectIssueKeys, eventPublisher);

        assertThatThrownBy(() -> service.handle(new CreateIssueCommand(projectId, "Title", null, "SUPER_URGENT", creatorId)))
                .isInstanceOf(DomainValidationException.class)
                .hasMessageContaining("Priority must be one of");
    }

    /** The key comes with the access check (ROADMAP 2.9): no second project read. */
    private static ProjectRef ref(UUID projectId) {
        return new ProjectRef(projectId, UUID.randomUUID(), "PRJ", false);
    }
}
