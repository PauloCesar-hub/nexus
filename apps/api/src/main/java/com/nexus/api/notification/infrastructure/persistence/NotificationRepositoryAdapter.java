package com.nexus.api.notification.infrastructure.persistence;

import com.nexus.api.notification.domain.model.Notification;
import com.nexus.api.notification.domain.repository.NotificationRepository;
import com.nexus.api.shared.domain.pagination.Keyset;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class NotificationRepositoryAdapter implements NotificationRepository {

    // Mirrors ProjectAccessService at read time, before pagination or counting.
    private static final String VISIBLE = """
             AND EXISTS (
                SELECT 1 FROM projects p
                JOIN organization_members om ON om.organization_id = p.organization_id
                    AND om.user_id = n.recipient_id
                WHERE p.id = n.project_id AND p.organization_id = n.tenant_id
                  AND (p.visibility = 'ORGANIZATION'
                    OR EXISTS (SELECT 1 FROM project_members pm
                               WHERE pm.project_id = p.id AND pm.organization_member_id = om.id)
                    OR EXISTS (SELECT 1 FROM role_permissions rp
                               JOIN permissions perm ON perm.id = rp.permission_id
                               WHERE rp.role_id = om.role_id AND perm.code = 'project.manage'))
            )
            """;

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
    @SuppressWarnings("unchecked")
    public List<Notification> findPage(UUID recipientId, boolean unreadOnly, Keyset after, int fetchSize) {
        String sql = "select n.* from notifications n where n.recipient_id = :recipientId" + VISIBLE
                + (unreadOnly ? " and n.read_at is null" : "")
                + (after == null ? "" : " and (n.created_at, n.id) < (:timestamp, :id)")
                + " order by n.created_at desc, n.id desc";
        Query query = entityManager.createNativeQuery(sql, Notification.class)
                .setParameter("recipientId", recipientId)
                .setMaxResults(fetchSize);
        if (after != null) {
            query.setParameter("timestamp", after.timestamp()).setParameter("id", after.id());
        }
        return query.getResultList();
    }

    @Override
    public boolean markRead(UUID notificationId, UUID recipientId) {
        int matched = jdbc.update("UPDATE notifications n SET read_at = COALESCE(n.read_at, now()) "
                + "WHERE n.id = ? AND n.recipient_id = ?" + VISIBLE, notificationId, recipientId);
        return matched == 1;
    }

    @Override
    public int markAllRead(UUID recipientId) {
        return jdbc.update("UPDATE notifications n SET read_at = now() "
                + "WHERE n.recipient_id = ? AND n.read_at IS NULL" + VISIBLE, recipientId);
    }

    @Override
    public int unreadCount(UUID recipientId) {
        return jdbc.queryForObject("SELECT count(*) FROM notifications n "
                + "WHERE n.recipient_id = ? AND n.read_at IS NULL" + VISIBLE, Integer.class, recipientId);
    }

    @Override
    public int deleteForRecipientInTenant(UUID recipientId, UUID tenantId) {
        return jdbc.update("DELETE FROM notifications WHERE recipient_id = ? AND tenant_id = ?", recipientId, tenantId);
    }
}
