import type { Metadata } from "next";
import Link from "next/link";
import { redirect } from "next/navigation";
import { orPage } from "@/lib/load";
import { sentence } from "@/lib/overview";
import { problemCode } from "@/lib/problem";
import { signedInApi } from "@/server/session";
import { Icon } from "@/ui/icons";
import { EmptyState, TimeAgo } from "@/ui/parts";
import { ProjectHeader } from "@/ui/ProjectHeader";

export const metadata: Metadata = { title: "Incidents" };

export default async function IncidentsPage({ params, searchParams }: {
  params: Promise<{ id: string }>;
  searchParams: Promise<{ view?: string | string[]; cursor?: string | string[] }>;
}) {
  const { id } = await params;
  const query = await searchParams;
  const all = query.view === "all";
  const cursor = typeof query.cursor === "string" ? query.cursor : undefined;
  const home = `/projects/${id}/incidents`;
  const base = all ? `${home}?view=all` : home;
  const api = await signedInApi();
  const [projectPage, incidentPage] = await Promise.all([
    api.GET("/projects/{id}", { params: { path: { id } } }),
    api.GET("/projects/{projectId}/incidents", {
      params: { path: { projectId: id }, query: { unresolvedOnly: !all, limit: 30, cursor } },
    }),
  ]);
  const project = orPage(projectPage);
  if (cursor && problemCode(incidentPage.error) === "invalid_cursor") redirect(base);
  const incidents = orPage(incidentPage);
  const items = incidents.items ?? [];

  return (
    <>
      <ProjectHeader api={api} project={project} active="incidents">
        {!project.archived && <Link className="button" href={`${home}/new`}><Icon name="plus" />New incident</Link>}
      </ProjectHeader>
      <div className="box">
        <div className="box-head">
          <nav className="tabs" aria-label="Incidents to show">
            <Link href={home} aria-current={all ? undefined : "page"}>Unresolved</Link>
            <Link href={`${home}?view=all`} aria-current={all ? "page" : undefined}>All</Link>
          </nav>
        </div>
        {items.length === 0 ? (
          <EmptyState icon="alert" title={all ? "No incidents yet" : "No unresolved incidents"} />
        ) : (
          <ul>
            {items.map((incident) => (
              <li key={incident.id} className="row">
                <span className="tone" data-tone={incident.status === "RESOLVED" ? "good" : "bad"}><Icon name="alert" /></span>
                <div className="row-main">
                  <Link className="row-title" href={`${home}/${incident.id}`}>{incident.title}</Link>
                  <div className="row-meta">
                    {incident.key} - {sentence(incident.status)} - opened <TimeAgo iso={incident.openedAt} />
                  </div>
                </div>
                <span className="badge severity" data-severity={incident.severity}>{incident.severity}</span>
              </li>
            ))}
          </ul>
        )}
      </div>
      <div className="pager">
        {cursor && <Link href={base}>Newest</Link>}
        {incidents.nextCursor && (
          <Link href={`${home}?${new URLSearchParams({ ...(all ? { view: "all" } : {}), cursor: incidents.nextCursor })}`}>
            Older
          </Link>
        )}
      </div>
    </>
  );
}
