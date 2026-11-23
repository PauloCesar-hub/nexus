package com.nexus.api.organization.infrastructure.persistence;

import com.nexus.api.organization.domain.model.Role;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RoleJpaRepository extends JpaRepository<Role, UUID> {

    Optional<Role> findByName(String name);
}
