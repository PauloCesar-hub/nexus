package com.nexus.api.issue.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.application.service.ProjectRef;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class IssueAccessServiceTest {

    @Mock
    private IssueRepository issueRepository;

    @Mock
    private ProjectAccessService projectAccessService;

    @Test
    void returnsIssueWhenCallerCanAccessItsProject() {
        UUID memberId = UUID.randomUUID();
        Issue issue = Issue.create(UUID.randomUUID(), 1, "Title", null, null, memberId);
        UUID issueId = UUID.randomUUID();
        when(issueRepository.findById(issueId)).thenReturn(Optional.of(issue));
        when(projectAccessService.visibleRef(issue.projectId(), memberId))
                .thenReturn(Optional.of(new ProjectRef(issue.projectId(), UUID.randomUUID(), "PRJ", false)));

        var service = new IssueAccessService(issueRepository, projectAccessService);

        assertThat(service.getForMember(issueId, memberId)).isEqualTo(issue);
        assertThat(service.viewForMember(issueId, memberId).key()).isEqualTo("PRJ-1");   // key from the same read
    }

    @Test
    void rejectsWhenIssueDoesNotExist() {
        UUID issueId = UUID.randomUUID();
        when(issueRepository.findById(issueId)).thenReturn(Optional.empty());

        var service = new IssueAccessService(issueRepository, projectAccessService);

        assertThatThrownBy(() -> service.getForMember(issueId, UUID.randomUUID()))
                .isInstanceOf(IssueAccessDeniedException.class);
    }

    @Test
    void issueOfAProjectTheCallerCannotSeeIsIssueAccessDenied() {
        UUID projectId = UUID.randomUUID();
        UUID issueId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        Issue issue = Issue.create(projectId, 1, "Title", null, null, UUID.randomUUID());
        when(issueRepository.findById(issueId)).thenReturn(Optional.of(issue));
        when(projectAccessService.visibleRef(projectId, outsiderId)).thenReturn(Optional.empty());

        var service = new IssueAccessService(issueRepository, projectAccessService);

        assertThatThrownBy(() -> service.getForMember(issueId, outsiderId))
                .isInstanceOf(IssueAccessDeniedException.class);
    }
}
