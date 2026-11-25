package com.nexus.api.organization.application.service;

/**
 * What a member may do inside an organization (ADR-013). Codes are rows of
 * the {@code permissions} table; which role holds which permission lives in
 * {@code role_permissions} (seeded in V4). {@code RbacSeedIntegrationTest}
 * keeps this enum and the data in sync.
 */
public enum OrganizationPermission {
    MEMBER_READ("member.read"),
    PROJECT_CREATE("project.create"),
    MEMBER_MANAGE("member.manage"),
    OWNER_MANAGE("owner.manage"),
    PROJECT_MANAGE("project.manage"),
    AUDIT_READ("audit.read"),
    TEAM_MANAGE("team.manage");

    private final String code;

    OrganizationPermission(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }
}
