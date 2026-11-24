package com.nexus.api.notification.infrastructure.persistence;

import com.nexus.api.notification.domain.model.Notification;
import com.nexus.api.notification.domain.repository.NotificationRepository;
import com.nexus.api.shared.domain.pagination.Keyset;
import com.nexus.api.shared.infrastructure.persistence.KeysetJpql;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class NotificationRepositoryAdapter implements NotificationRepository {

    private final EntityManager entityManager;
    private final JdbcTemplate jdbc;

    public NotificationRepositoryAdapter(EntityManager entityManager, JdbcTemplate jdbc) {
        this.entityManager = entityManager;
        this.jdbc = jdbc;
    }

    @Override
    public boolean addIfAbsent(Notification n) {
        return jdbc.update("""
                INSERT INTO notifications (id, recipient_id, tenant_id, type, issue_id, project_id, actor_id, event_id,
                                           data, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                ON CONFLICT (event_id, recipient_id) DO NOTHING
                """, n.id(), n.recipientId(), n.tenantId(), n.type().name(), n.issueId(), n.projectId(), n.actorId(),
                n.eventId(), n.data(), Timestamp.from(n.createdAt())) == 1;
    }

    @Override
    public List<Notification> findPage(UUID recipientId, boolean unreadOnly, Keyset after, int fetchSize) {
        String jpql = "select n from Notification n where n.recipientId = :recipientId"
                + (unreadOnly ? " and n.readAt is null" : "")
                + KeysetJpql.after("n", "createdAt", true, after)
                + KeysetJpql.orderBy("n", "createdAt", true);
        TypedQuery<Notification> query = entityManager.createQuery(jpql, Notification.class)
                .setParameter("recipientId", recipientId);
        return KeysetJpql.bind(query, after, fetchSize).getResultList();
    }

    @Override
    public boolean markRead(UUID notificationId, UUID recipientId) {
        jdbc.update("UPDATE notifications SET read_at = now() WHERE id = ? AND recipient_id = ? AND read_at IS NULL",
                notificationId, recipientId);
        return jdbc.queryForObject("SELECT count(*) FROM notifications WHERE id = ? AND recipient_id = ?",
                Integer.class, notificationId, recipientId) == 1;
    }

    @Override
    public int markAllRead(UUID recipientId) {
        return jdbc.update("UPDATE notifications SET read_at = now() WHERE recipient_id = ? AND read_at IS NULL",
                recipientId);
    }

    @Override
    public int unreadCount(UUID recipientId) {
        return jdbc.queryForObject("SELECT count(*) FROM notifications WHERE recipient_id = ? AND read_at IS NULL",
                Integer.class, recipientId);
    }

    @Override
    public int deleteForRecipientInTenant(UUID recipientId, UUID tenantId) {
        return jdbc.update("DELETE FROM notifications WHERE recipient_id = ? AND tenant_id = ?", recipientId, tenantId);
    }
}
