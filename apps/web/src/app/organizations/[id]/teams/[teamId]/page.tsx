import type { Metadata } from "next";
import { ActionButton } from "@/lib/ActionButton";
import { ChangeForm } from "@/lib/ChangeForm";
import { orPage } from "@/lib/load";
import { firstMembers } from "@/server/people";
import { signedInApi } from "@/server/session";
import { OrganizationHeader } from "@/ui/OrganizationHeader";
import { Avatar } from "@/ui/parts";
import { addTeamMember, removeTeamMember, setTeamArchived, updateTeam } from "../actions";

export const metadata: Metadata = { title: "Team" };

export default async function TeamPage({ params }: { params: Promise<{ id: string; teamId: string }> }) {
  const { id, teamId } = await params;
  const api = await signedInApi();
  const path = { organizationId: id, teamId };
  const [teamPage, memberPage, people] = await Promise.all([
    api.GET("/organizations/{organizationId}/teams/{teamId}", { params: { path } }),
    api.GET("/organizations/{organizationId}/teams/{teamId}/members", { params: { path } }),
    firstMembers(api, id),
  ]);
  const team = orPage(teamPage);
  const members = orPage(memberPage);
  const already = new Set(members.map((member) => member.userId));
  const candidates = people.filter((person) => !already.has(person.userId));

  return (
    <>
      <OrganizationHeader api={api} id={id} active="teams" page={team.name} />
      <div className="page-head">
        <h1>{team.name}</h1>
        <span className="badge">{team.slug}</span>
        {team.archived && <span className="badge">Archived</span>}
      </div>
      {team.description && <p className="muted">{team.description}</p>}
      <div className="settings">
        <section className="card">
          <h2>People</h2>
          {members.length === 0 && <p className="muted">No one yet.</p>}
          <ul className="plain-list">
            {members.map((member) => (
              <li key={member.userId} className="row">
                <Avatar name={member.displayName ?? ""} seed={member.userId} size={28} />
                <div className="row-main">{member.displayName}<div className="row-meta">{member.email}</div></div>
                {!team.archived && (
                  <ActionButton danger confirm={`Remove ${member.displayName} from the team?`}
                    action={removeTeamMember.bind(null, id, teamId, member.userId ?? "")}>Remove</ActionButton>
                )}
              </li>
            ))}
          </ul>
          {!team.archived && candidates.length > 0 && (
            <ChangeForm key={members.length} action={addTeamMember.bind(null, id, teamId)} submit="Add to the team"
              fields={[{
                name: "userId", label: "Person", value: "", hint: "The first 100 members of the organization.",
                options: [
                  { value: "", label: "Choose a person" },
                  ...candidates.map((person) => ({
                    value: person.userId ?? "", label: `${person.displayName} (${person.email})`,
                  })),
                ],
              }]} />
          )}
        </section>
        {!team.archived && (
          <section className="card">
            <h2>Details</h2>
            <ChangeForm key={team.version} action={updateTeam.bind(null, id, teamId, team.version ?? 0)} submit="Save"
              fields={[
                { name: "name", label: "Name", value: team.name ?? "", maxLength: 100 },
                { name: "description", label: "Description (optional)", value: team.description ?? "", maxLength: 1000, optional: true },
              ]} />
          </section>
        )}
        <section className="card danger-zone">
          <h2>{team.archived ? "Restore this team" : "Archive this team"}</h2>
          <p className="muted">Nothing is deleted, and an archived team can be restored.</p>
          <ActionButton key={String(team.archived)} danger={!team.archived}
            confirm={team.archived ? "Restore this team?" : "Archive this team?"}
            action={setTeamArchived.bind(null, id, teamId, !team.archived)}>
            {team.archived ? "Restore team" : "Archive team"}
          </ActionButton>
        </section>
      </div>
    </>
  );
}
