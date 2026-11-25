package com.nexus.api.team.application.service;

import com.nexus.api.shared.domain.StateConflictException;

/** 409 team_member_limit_reached: at most {@value TeamService#MAX_MEMBERS} people per team. */
public class TeamMemberLimitReachedException extends StateConflictException {

    public TeamMemberLimitReachedException() {
        super("team_member_limit_reached", "This team has reached the maximum of " + TeamService.MAX_MEMBERS
                + " members.");
    }
}
