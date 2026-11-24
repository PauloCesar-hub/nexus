package com.nexus.api.issue.interfaces.rest;

/** Create: name required, color optional. Update: null fields stay unchanged. */
public record LabelRequest(String name, String color) {
}
