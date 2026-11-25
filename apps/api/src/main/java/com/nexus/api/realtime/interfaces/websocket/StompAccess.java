package com.nexus.api.realtime.interfaces.websocket;

import com.nexus.api.identity.application.query.UserDirectory;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.shared.security.TenantContext;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Who may receive what (ADR-031). Runs on broker threads, not request threads:
 * the access check enters a tenant (ADR-022) and that MUST be cleared every
 * time, or the next message on the same pooled thread would run in it.
 */
@Component
public class StompAccess {

    static final String NOTIFICATIONS = "/user/queue/notifications";
    private static final Pattern PROJECT_TOPIC = Pattern.compile(
            "^/topic/projects/([0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12})$");

    private final ProjectAccessService projectAccess;

    private final UserDirectory users;

    public StompAccess(ProjectAccessService projectAccess, UserDirectory users) {
        this.projectAccess = projectAccess;
        this.users = users;
    }

    static Optional<UUID> projectOf(String destination) {
        if (destination == null) {
            return Optional.empty();
        }
        Matcher m = PROJECT_TOPIC.matcher(destination);
        return m.matches() ? Optional.of(UUID.fromString(m.group(1))) : Optional.empty();
    }

    /** May this user subscribe to / keep receiving from this destination? */
    public boolean allowed(UUID userId, String destination) {
        if (!users.isActive(userId)) {
            return false;
        }
        if (NOTIFICATIONS.equals(destination)) {
            return true;   // Spring resolves /user/... to this session's own user
        }
        Optional<UUID> project = projectOf(destination);
        if (project.isEmpty()) {
            return false;   // deny by default: unknown destinations are not subscribable
        }
        try {
            return projectAccess.canSee(project.get(), userId);
        } finally {
            TenantContext.clear();
        }
    }
}
