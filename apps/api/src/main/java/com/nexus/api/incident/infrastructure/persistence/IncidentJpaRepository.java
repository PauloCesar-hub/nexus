package com.nexus.api.incident.infrastructure.persistence;

import com.nexus.api.incident.domain.model.Incident;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IncidentJpaRepository extends JpaRepository<Incident, UUID> {
}
