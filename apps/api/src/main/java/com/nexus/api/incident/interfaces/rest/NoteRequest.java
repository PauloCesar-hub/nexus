package com.nexus.api.incident.interfaces.rest;

import jakarta.validation.constraints.NotNull;

/** Plain text, stored verbatim (ADR-016). */
public record NoteRequest(@NotNull String text) {
}
