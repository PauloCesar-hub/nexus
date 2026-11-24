package com.nexus.api.audit.interfaces.rest;

import com.nexus.api.audit.application.query.AuditEntry;
import com.nexus.api.audit.application.query.ListAuditEventsQuery;
import com.nexus.api.shared.interfaces.rest.PageResponse;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read side of the audit trail (ROADMAP 4.3, ADR-024). There is no write endpoint. */
@RestController
public class AuditEventsController {

    private final ListAuditEventsQuery listAuditEvents;

    public AuditEventsController(ListAuditEventsQuery listAuditEvents) {
        this.listAuditEvents = listAuditEvents;
    }

    @GetMapping("/organizations/{organizationId}/audit-events")
    public PageResponse<AuditEntry> list(@PathVariable UUID organizationId,
                                         @RequestParam(required = false) String type,
                                         @RequestParam(required = false) UUID actorId,
                                         @RequestParam(required = false) UUID resourceId,
                                         @RequestParam(required = false) Integer limit,
                                         @RequestParam(required = false) String cursor) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        return PageResponse.from(listAuditEvents.list(organizationId, caller.userId(), type, actorId, resourceId, limit,
                cursor), entry -> entry);
    }
}
