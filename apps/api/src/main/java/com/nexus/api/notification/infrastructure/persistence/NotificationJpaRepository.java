package com.nexus.api.notification.infrastructure.persistence;

import com.nexus.api.notification.domain.model.Notification;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationJpaRepository extends JpaRepository<Notification, UUID> {
}
