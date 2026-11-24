package com.nexus.api.notification.domain.repository;

import com.nexus.api.notification.domain.model.Notification;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.List;
import java.util.UUID;

public interface NotificationRepository {

    /** Insert unless this event already notified this person (uq_notifications_event_recipient). */
    boolean addIfAbsent(Notification notification);

    /** Newest first, keyset on (created_at, id) - idx_notifications_recipient_created (V21). */
    List<Notification> findPage(UUID recipientId, boolean unreadOnly, Keyset after, int fetchSize);

    /** Idempotent: true if this person's notification exists (read now or before). */
    boolean markRead(UUID notificationId, UUID recipientId);

    int markAllRead(UUID recipientId);

    int unreadCount(UUID recipientId);

    int deleteForRecipientInTenant(UUID recipientId, UUID tenantId);
}
