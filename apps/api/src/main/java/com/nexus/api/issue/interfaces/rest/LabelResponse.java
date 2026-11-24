package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.domain.model.Label;
import java.util.UUID;

public record LabelResponse(UUID id, String name, String color) {

    public static LabelResponse from(Label label) {
        return new LabelResponse(label.id(), label.name(), label.color());
    }
}
