package com.nexus.api.incident.application.service;

/** 404 incident_not_found; also when it belongs to another project. */
public class IncidentNotFoundException extends RuntimeException {

    public IncidentNotFoundException() {
        super("Incident not found in this project.");
    }
}
