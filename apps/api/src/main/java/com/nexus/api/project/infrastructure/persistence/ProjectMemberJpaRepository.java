package com.nexus.api.project.infrastructure.persistence;

import com.nexus.api.project.domain.model.ProjectMember;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectMemberJpaRepository extends JpaRepository<ProjectMember, UUID> {
}
