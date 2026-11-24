package com.nexus.api.identity.interfaces.rest;

import com.nexus.api.identity.application.query.CurrentUser;
import com.nexus.api.identity.application.query.CurrentUserQuery;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /me} - the first protected resource in Nexus. Its only purpose
 * is to prove the "Authentication → Identity" leg of the pipeline
 * (project brief, section 10) actually works: a valid access token in,
 * the caller's own identity out. No org/tenant/authorization concerns here
 * yet - those arrive with the Organization bounded context.
 */
@RestController
public class MeController {

    private final CurrentUserQuery currentUserQuery;

    public MeController(CurrentUserQuery currentUserQuery) {
        this.currentUserQuery = currentUserQuery;
    }

    @GetMapping("/me")
    public ResponseEntity<MeResponse> me() {
        AuthenticatedPrincipal principal = CurrentPrincipalHolder.require();
        CurrentUser user = currentUserQuery.get(principal.userId());
        return ResponseEntity.ok(new MeResponse(user.id(), user.email(), user.displayName(), user.emailVerified()));
    }
}
