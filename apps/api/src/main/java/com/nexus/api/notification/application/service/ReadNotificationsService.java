package com.nexus.api.notification.application.service;

import com.nexus.api.notification.domain.repository.NotificationRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Marking notifications read: idempotent, own notifications only (ADR-029). */
@Service
public class ReadNotificationsService {

    private final NotificationRepository repository;

    public ReadNotificationsService(NotificationRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public void markRead(UUID notificationId, UUID callerId) {
        if (!repository.markRead(notificationId, callerId)) {
            throw new NotificationNotFoundException();
        }
    }

    @Transactional
    public int markAllRead(UUID callerId) {
        return repository.markAllRead(callerId);
    }
}
