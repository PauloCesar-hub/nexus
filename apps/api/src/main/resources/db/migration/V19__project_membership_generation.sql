-- Bind grants to a particular organization membership. Removing that membership
-- revokes its project grants in the same transaction, even with the relay paused.
ALTER TABLE project_members ADD COLUMN organization_member_id UUID;

UPDATE project_members pm
SET organization_member_id = om.id
FROM projects p
JOIN organization_members om ON om.organization_id = p.organization_id
WHERE p.id = pm.project_id
  AND om.user_id = pm.user_id
  AND pm.created_at >= om.created_at;

-- Previous asynchronous cleanup may have left grants from an earlier membership.
DELETE FROM project_members WHERE organization_member_id IS NULL;

ALTER TABLE project_members ALTER COLUMN organization_member_id SET NOT NULL;
ALTER TABLE project_members ADD CONSTRAINT fk_project_member_organization_membership
    FOREIGN KEY (organization_member_id) REFERENCES organization_members (id) ON DELETE CASCADE;
CREATE INDEX idx_project_members_organization_member ON project_members (organization_member_id);
