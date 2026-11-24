package com.nexus.api.audit.infrastructure.persistence;

import com.nexus.api.audit.domain.model.AuditEvent;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditEventJpaRepository extends JpaRepository<AuditEvent, UUID> {
}
