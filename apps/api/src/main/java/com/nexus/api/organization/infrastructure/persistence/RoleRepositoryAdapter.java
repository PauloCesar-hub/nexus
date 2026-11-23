package com.nexus.api.organization.infrastructure.persistence;

import com.nexus.api.organization.domain.model.Role;
import com.nexus.api.organization.domain.repository.RoleRepository;
import java.util.Optional;
import org.springframework.stereotype.Repository;

@Repository
public class RoleRepositoryAdapter implements RoleRepository {

    private final RoleJpaRepository jpaRepository;

    public RoleRepositoryAdapter(RoleJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public Optional<Role> findByName(String name) {
        return jpaRepository.findByName(name);
    }
}
