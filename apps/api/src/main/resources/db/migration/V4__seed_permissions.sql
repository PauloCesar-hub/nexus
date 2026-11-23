-- ROADMAP 2.2 / ADR-013: organization permissions and the role -> permission
-- matrix. Codes must match organization.application.service.OrganizationPermission;
-- RbacSeedIntegrationTest fails if code and data ever diverge.
--
--   permission       OWNER  ADMIN  MEMBER
--   member.read        x      x      x
--   project.create     x      x
--   member.manage      x      x            (add/remove/re-role MEMBER and ADMIN)
--   owner.manage       x                   (grant/revoke OWNER, remove an OWNER)

INSERT INTO permissions (code, description) VALUES
    ('member.read',    'See the members of the organization and their roles'),
    ('project.create', 'Create projects in the organization'),
    ('member.manage',  'Add, remove and change the role of MEMBER and ADMIN members'),
    ('owner.manage',   'Grant or revoke the OWNER role and remove owners');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
JOIN permissions p ON
       (r.name = 'OWNER'  AND p.code IN ('member.read', 'project.create', 'member.manage', 'owner.manage'))
    OR (r.name = 'ADMIN'  AND p.code IN ('member.read', 'project.create', 'member.manage'))
    OR (r.name = 'MEMBER' AND p.code IN ('member.read'));
