package com.nexus.api.issue.application.service;

/** 409 label_name_taken (names are unique per project, case-insensitively). */
public class LabelNameTakenException extends RuntimeException {

    public LabelNameTakenException() {
        super("A label with that name already exists in this project.");
    }
}
