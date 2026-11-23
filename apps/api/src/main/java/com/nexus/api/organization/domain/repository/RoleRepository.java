package com.nexus.api.organization.domain.repository;

import com.nexus.api.organization.domain.model.Role;
import java.util.Optional;

public interface RoleRepository {

    Optional<Role> findByName(String name);
}
