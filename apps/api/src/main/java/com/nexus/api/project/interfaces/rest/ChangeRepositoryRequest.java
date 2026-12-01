package com.nexus.api.project.interfaces.rest;

import jakarta.validation.constraints.Size;

/** {@code url} null or blank removes the link. The format is checked by {@code RepositoryUrl}. */
public record ChangeRepositoryRequest(@Size(max = 300) String url) {
}
