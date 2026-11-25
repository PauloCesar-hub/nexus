package com.nexus.api.team.infrastructure.persistence;

import com.nexus.api.team.domain.model.Team;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TeamJpaRepository extends JpaRepository<Team, UUID> {
}
