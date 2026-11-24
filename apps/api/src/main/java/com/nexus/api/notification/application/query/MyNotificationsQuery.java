package com.nexus.api.notification.application.query;

import com.nexus.api.notification.domain.model.Notification;
import com.nexus.api.notification.domain.repository.NotificationRepository;
import com.nexus.api.shared.application.pagination.Pagination;
import com.nexus.api.shared.application.pagination.Slice;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** {@code GET /me/notifications}: the caller's own, newest first, keyset-paginated (ADR-012/029). */
@Service
public class MyNotificationsQuery {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final NotificationRepository repository;

    public MyNotificationsQuery(NotificationRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Slice<NotificationView> list(UUID callerId, boolean unreadOnly, Integer requestedLimit, String cursor) {
        int limit = Pagination.limit(requestedLimit);
        String fingerprint = Pagination.fingerprint("notifications", callerId, unreadOnly);
        Keyset after = Pagination.decode(cursor, fingerprint);
        List<Notification> page = repository.findPage(callerId, unreadOnly, after, limit + 1);
        Slice<Notification> slice = Pagination.slice(page, limit, n -> new Keyset(n.createdAt(), n.id()), fingerprint);
        return new Slice<>(slice.items().stream().map(MyNotificationsQuery::view).toList(), slice.nextCursor());
    }

    @Transactional(readOnly = true)
    public int unreadCount(UUID callerId) {
        return repository.unreadCount(callerId);
    }

    private static NotificationView view(Notification n) {
        return new NotificationView(n.id(), n.type().name(), n.tenantId(), n.projectId(), n.issueId(), n.actorId(),
                JSON.readValue(n.data(), MAP), n.createdAt(), n.readAt());
    }
}
