import type { Metadata } from "next";
import { randomUUID } from "node:crypto";
import Link from "next/link";
import { redirect } from "next/navigation";
import { DraftForm } from "@/lib/DraftForm";
import { orPage } from "@/lib/load";
import { problemCode } from "@/lib/problem";
import { signedInApi } from "@/server/session";
import { Icon } from "@/ui/icons";
import { OrganizationHeader } from "@/ui/OrganizationHeader";
import { EmptyState } from "@/ui/parts";
import { createTeam } from "./actions";

export const metadata: Metadata = { title: "Teams" };

export default async function TeamsPage({ params, searchParams }: {
  params: Promise<{ id: string }>; searchParams: Promise<{ cursor?: string | string[] }>;
}) {
  const { id } = await params;
  const query = await searchParams;
  const cursor = typeof query.cursor === "string" ? query.cursor : undefined;
  const base = `/organizations/${id}/teams`;
  const api = await signedInApi();
  const result = await api.GET("/organizations/{organizationId}/teams", {
    params: { path: { organizationId: id }, query: { limit: 50, cursor } },
  });
  if (cursor && problemCode(result.error) === "invalid_cursor") redirect(base);
  const teams = orPage(result);
  const items = teams.items ?? [];
  return (
    <>
      <OrganizationHeader api={api} id={id} active="teams" />
      <div className="page-head"><h1>Teams</h1></div>
      <div className="box">
        {items.length === 0 ? (
          <EmptyState icon="team" title="No teams yet"><p>Teams group the people of the organization.</p></EmptyState>
        ) : (
          <ul>
            {items.map((team) => (
              <li key={team.id} className="row">
                <span className="muted"><Icon name="team" /></span>
                <div className="row-main">
                  <Link className="row-title" href={`${base}/${team.id}`}>{team.name}</Link>
                  <span className="badge">{team.slug}</span>
                  {team.archived && <> <span className="badge">Archived</span></>}
                  {team.description && <div className="muted">{team.description}</div>}
                </div>
              </li>
            ))}
          </ul>
        )}
      </div>
      <div className="pager">
        {cursor && <Link href={base}>First teams</Link>}
        {teams.nextCursor && <Link href={`?${new URLSearchParams({ cursor: teams.nextCursor })}`}>Next teams</Link>}
      </div>
      <section className="card aside-form">
        <h2>New team</h2>
        <DraftForm key={id} action={createTeam} hidden={{ organizationId: id }} initialKey={randomUUID()}
          submit="Create team"
          fields={[
            { name: "name", label: "Name", maxLength: 100, hint: "Only owners and admins can manage teams." },
            {
              name: "slug", label: "Short name", maxLength: 40, pattern: "[a-z0-9][a-z0-9\\-]*",
              hint: "Lower-case letters, digits and hyphens. It cannot be changed later.",
            },
            { name: "description", label: "Description (optional)", maxLength: 1000, optional: true },
          ]} />
      </section>
    </>
  );
}
