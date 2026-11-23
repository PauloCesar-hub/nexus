package com.nexus.api.shared.application.pagination;

import com.nexus.api.shared.domain.DomainValidationException;

/** The cursor is malformed, or was issued for a different sort/filter combination. -> 400 invalid_cursor. */
public class InvalidCursorException extends DomainValidationException {

    public InvalidCursorException() {
        super("Invalid cursor for this listing: start again without a cursor, or keep the same sort and filters.");
    }
}
