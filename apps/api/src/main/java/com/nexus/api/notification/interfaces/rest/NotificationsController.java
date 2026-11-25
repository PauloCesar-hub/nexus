package com.nexus.api.notification.interfaces.rest;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.nexus.api.notification.application.query.MyNotificationsQuery;
import com.nexus.api.notification.application.query.NotificationView;
import com.nexus.api.notification.application.service.ReadNotificationsService;
import com.nexus.api.shared.interfaces.rest.PageResponse;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The caller's in-app notifications (ROADMAP 5.4, ADR-029). */
@RestController
public class NotificationsController {

    private final MyNotificationsQuery query;
    private final ReadNotificationsService reads;

    public NotificationsController(MyNotificationsQuery query, ReadNotificationsService reads) {
        this.query = query;
        this.reads = reads;
    }

    @GetMapping("/me/notifications")
    public PageResponse<NotificationView> list(@RequestParam(defaultValue = "false") boolean unread,
                                               @RequestParam(required = false) Integer limit,
                                               @RequestParam(required = false) String cursor) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return PageResponse.from(query.list(caller, unread, limit, cursor), view -> view);
    }

    @GetMapping("/me/notifications/unread-count")
    public Map<String, Integer> unreadCount() {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return Map.of("unread", query.unreadCount(caller));
    }

    @ApiResponse(responseCode = "204", description = "No Content")
    @PostMapping("/me/notifications/{id}/read")
    public ResponseEntity<Void> markRead(@PathVariable UUID id) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        reads.markRead(id, caller);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/me/notifications/read-all")
    public Map<String, Integer> markAllRead() {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return Map.of("marked", reads.markAllRead(caller));
    }
}
