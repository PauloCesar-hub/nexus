package com.nexus.api.team.application.service;

/** 404 team_not_found; also when it belongs to another organization. */
public class TeamNotFoundException extends RuntimeException {

    public TeamNotFoundException() {
        super("Team not found in this organization.");
    }
}
