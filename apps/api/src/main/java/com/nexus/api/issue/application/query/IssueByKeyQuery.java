package com.nexus.api.issue.application.query;

import com.nexus.api.issue.application.service.IssueAccessDeniedException;
import com.nexus.api.issue.application.service.IssueAccessService;
import com.nexus.api.issue.application.service.IssueView;
import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.project.application.service.ProjectIssueKeys;
import com.nexus.api.shared.domain.DomainValidationException;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code GET /organizations/{orgId}/issues/{key}} - resolve {@code NEXUS-123}
 * (ADR-018). Every way of not finding it - not a member, unknown project key,
 * unknown number, PRIVATE project, issue in the trash - is the same 404.
 */
@Service
public class IssueByKeyQuery {

    private static final Pattern KEY = Pattern.compile("^([A-Z][A-Z0-9]{1,9})-([1-9][0-9]{0,8})$");

    private final OrganizationAccessService organizationAccessService;
    private final ProjectIssueKeys projectIssueKeys;
    private final IssueRepository issueRepository;
    private final IssueAccessService issueAccessService;

    public IssueByKeyQuery(OrganizationAccessService organizationAccessService, ProjectIssueKeys projectIssueKeys,
                           IssueRepository issueRepository, IssueAccessService issueAccessService) {
        this.organizationAccessService = organizationAccessService;
        this.projectIssueKeys = projectIssueKeys;
        this.issueRepository = issueRepository;
        this.issueAccessService = issueAccessService;
    }

    @Transactional(readOnly = true)
    public IssueView find(UUID organizationId, String rawKey, UUID callerId) {
        Matcher m = KEY.matcher(rawKey == null ? "" : rawKey.trim().toUpperCase(Locale.ROOT));
        if (!m.matches()) {
            throw new DomainValidationException("Issue key must look like NEXUS-123.");
        }
        if (!organizationAccessService.isMember(organizationId, callerId)) {
            throw new IssueAccessDeniedException();
        }
        UUID projectId = projectIssueKeys.projectIdOf(organizationId, m.group(1))
                .orElseThrow(IssueAccessDeniedException::new);
        Issue issue = issueRepository.findByProjectIdAndNumber(projectId, Integer.parseInt(m.group(2)))
                .orElseThrow(IssueAccessDeniedException::new);
        return issueAccessService.viewForMember(issue.id(), callerId);   // visibility + trash, same 404
    }
}
