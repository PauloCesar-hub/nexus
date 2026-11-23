package com.nexus.api.organization.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/**
 * A named role a user can hold within an organization (OWNER, ADMIN,
 * MEMBER - seeded by {@code V2__seed_roles.sql}). Deliberately not created
 * by application code in this sprint - roles are a fixed catalog, not
 * user-manageable yet. Permission-level authorization (the {@code roles}
 * &lt;-&gt; {@code permissions} join) isn't enforced anywhere yet either;
 * see the migration's comment for why that's deferred rather than
 * pre-built.
 */
@Entity
@Table(name = "roles")
public class Role {

    @Id
    private UUID id;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "description")
    private String description;

    protected Role() {
        // required by JPA
    }

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }
}
