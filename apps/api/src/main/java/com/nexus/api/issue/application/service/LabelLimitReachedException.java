package com.nexus.api.issue.application.service;

import com.nexus.api.shared.domain.StateConflictException;

/** 409 label_limit_reached: an import would leave the project with too many labels (ADR-074). */
public class LabelLimitReachedException extends StateConflictException {

    public LabelLimitReachedException() {
        super("label_limit_reached", "An import can leave a project with at most "
                + ImportIssuesService.MAX_PROJECT_LABELS + " labels.");
    }
}
