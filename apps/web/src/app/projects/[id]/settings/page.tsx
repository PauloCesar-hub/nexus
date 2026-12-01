import type { Metadata } from "next";
import { randomUUID } from "node:crypto";
import Link from "next/link";
import { redirect } from "next/navigation";
import { ActionButton } from "@/lib/ActionButton";
import { ChangeForm } from "@/lib/ChangeForm";
import { DraftForm } from "@/lib/DraftForm";
import { orPage } from "@/lib/load";
import { problemCode } from "@/lib/problem";
import { signedInApi } from "@/server/session";
import { Icon } from "@/ui/icons";
import { Avatar } from "@/ui/parts";
import { ProjectHeader } from "@/ui/ProjectHeader";
import { addProjectMember, changeRepository, changeVisibility, removeProjectMember, setArchived } from "./actions";

export const metadata: Metadata = { title: "Project settings" };

export default async function ProjectSettingsPage({ params, searchParams }: {
  params: Promise<{ id: string }>; searchParams: Promise<{ cursor?: string | string[] }>;
}) {
  const { id } = await params;
  const query = await searchParams;
  const cursor = typeof query.cursor === "string" ? query.cursor : undefined;
  const api = await signedInApi();
  const [projectPage, memberPage] = await Promise.all([
    api.GET("/projects/{id}", { params: { path: { id } } }),
    api.GET("/projects/{projectId}/members", { params: { path: { projectId: id }, query: { limit: 50, cursor } } }),
  ]);
  const project = orPage(projectPage);
  if (cursor && problemCode(memberPage.error) === "invalid_cursor") redirect(`/projects/${id}/settings`);
  const members = orPage(memberPage);

  return (
    <>
      <ProjectHeader api={api} project={project} active="settings" />
      <p className="muted">Only people who manage the project can change these settings. Anyone can leave it.</p>
      <div className="settings">
        <section className="card">
          <h2>Who can see this project</h2>
          <ChangeForm key={project.visibility} action={changeVisibility.bind(null, id)} submit="Change visibility"
            confirm="This takes effect immediately. Change it?"
            fields={[{
              name: "visibility", label: "Visible to", value: project.visibility ?? "PRIVATE",
              hint: "When it becomes private, everyone else in the organization loses access, except owners and admins.",
              options: [
                { value: "PRIVATE", label: "Project members, admins and owners" },
                { value: "ORGANIZATION", label: "Everyone in the organization" },
              ],
            }]} />
        </section>

        <section className="card">
          <h2>Project members</h2>
          <p className="muted">They can see the project even when it is private.</p>
          {(members.items ?? []).length === 0 && <p>No one has been added.</p>}
          <ul className="plain-list">
            {(members.items ?? []).map((member) => (
              <li key={member.userId} className="row">
                <Avatar name={member.displayName ?? ""} seed={member.userId} size={28} />
                <div className="row-main">{member.displayName}<div className="row-meta">{member.email}</div></div>
                <ActionButton danger confirm={`Remove ${member.displayName} from this project?`}
                  action={removeProjectMember.bind(null, id, member.userId ?? "")}>Remove</ActionButton>
              </li>
            ))}
          </ul>
          <div className="pager">
            {cursor && <Link href={`/projects/${id}/settings`}>First members</Link>}
            {members.nextCursor && <Link href={`?${new URLSearchParams({ cursor: members.nextCursor })}`}>Next members</Link>}
          </div>
          <DraftForm key={id} action={addProjectMember} hidden={{ projectId: id }} initialKey={randomUUID()}
            submit="Add to the project"
            fields={[{
              name: "email", label: "E-mail", type: "email", maxLength: 320,
              hint: "The person must already be in the organization.",
            }]} />
        </section>

        <section className="card">
          <h2>Code repository</h2>
          <p className="muted">Adds a Code button with commands for HTTPS, SSH and, on GitHub, the GitHub CLI. The code
            stays where it is. Nexus never connects to this address.</p>
          <ChangeForm key={`repository-${project.repositoryUrl}`} action={changeRepository.bind(null, id)}
            submit="Save repository" done="Saved."
            fields={[{
              name: "url", label: "Address", value: project.repositoryUrl ?? "", maxLength: 300, optional: true,
              hint: "For example https://github.com/owner/name or git@github.com:owner/name.git, without a password or token. Leave it empty to remove the link.",
            }]} />
        </section>

        <section className="card">
          <h2>Import and export</h2>
          <p className="muted">Import issues from GitHub, GitLab, a CSV file or another Nexus project. The export has
            every issue outside the trash, without comments or people.</p>
          <span className="action">
            <Link className="button secondary" href={`/projects/${id}/import`}>Import issues</Link>
            <a className="button secondary" href={`/projects/${id}/export`} download>Export issues</a>
          </span>
        </section>

        <section className="card">
          <h2>Trash</h2>
          <p className="muted">Issues in the trash can be restored. Nothing deletes them permanently.</p>
          <Link className="button secondary" href={`/projects/${id}/trash`}><Icon name="trash" />Open the trash</Link>
        </section>

        <section className="card danger-zone">
          <h2>{project.archived ? "Restore this project" : "Archive this project"}</h2>
          <p className="muted">
            {project.archived
              ? "People will be able to change its issues again."
              : "Its content becomes read-only. Nothing is deleted, and you can restore it at any time."}
          </p>
          <ActionButton key={String(project.archived)} danger={!project.archived}
            confirm={project.archived ? "Restore this project?" : "Archive this project?"}
            action={setArchived.bind(null, id, !project.archived)}>
            {project.archived ? "Restore project" : "Archive project"}
          </ActionButton>
        </section>
      </div>
    </>
  );
}
