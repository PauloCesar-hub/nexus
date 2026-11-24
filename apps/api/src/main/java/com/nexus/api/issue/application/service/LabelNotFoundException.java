package com.nexus.api.issue.application.service;

/** 404 label_not_found; also when the label belongs to another project. */
public class LabelNotFoundException extends RuntimeException {

    public LabelNotFoundException() {
        super("Label not found in this project.");
    }
}
