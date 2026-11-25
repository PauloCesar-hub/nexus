package com.nexus.api.team.application.service;

/**
 * 409 team_slug_taken: slugs are unique per organization, archived teams
 * included (restore it instead). Accepted tradeoff: it confirms the slug exists
 * - to someone who can already list the organization's teams.
 */
public class TeamSlugTakenException extends RuntimeException {

    public TeamSlugTakenException() {
        super("A team with that slug already exists in this organization.");
    }
}
