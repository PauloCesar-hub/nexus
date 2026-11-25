package com.nexus.api.deployment.infrastructure.persistence;

import com.nexus.api.deployment.domain.model.Deployment;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeploymentJpaRepository extends JpaRepository<Deployment, UUID> {
}
