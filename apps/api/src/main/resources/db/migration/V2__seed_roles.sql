-- V2__seed_roles.sql
-- Seeds the base roles referenced by organization_members.role_id.
--
-- Deliberately NOT seeding permissions / role_permissions yet: there is no
-- permission-enforcing authorization code in this sprint (Organization only
-- checks "is this user a member at all", not per-permission). Wiring
-- granular permissions here now would be schema decoration nobody reads -
-- see project brief section 8's own rule against exactly that kind of
-- premature completeness ("nada de depois eu coloco índice" cuts both ways:
-- don't pre-build structure nothing uses yet either).

INSERT INTO roles (name, description) VALUES
    ('OWNER', 'Full control over the organization. Assigned automatically to whoever creates it.'),
    ('ADMIN', 'Can manage projects and members. Cannot delete the organization or transfer ownership.'),
    ('MEMBER', 'Standard member with access to projects they are assigned to.');
