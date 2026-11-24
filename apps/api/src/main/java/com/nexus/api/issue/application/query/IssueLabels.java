package com.nexus.api.issue.application.query;

import com.nexus.api.issue.domain.model.Label;
import com.nexus.api.issue.domain.repository.LabelRepository;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Labels for issue responses, in ONE query per page of issues (ADR-016). The
 * caller has already passed the issue/project access check.
 */
@Service
public class IssueLabels {

    private final LabelRepository labelRepository;

    public IssueLabels(LabelRepository labelRepository) {
        this.labelRepository = labelRepository;
    }

    @Transactional(readOnly = true)
    public Map<UUID, List<Label>> of(Collection<UUID> issueIds) {
        return labelRepository.labelsOfIssues(issueIds);
    }
}
