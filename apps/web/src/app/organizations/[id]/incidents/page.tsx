import type { Metadata } from "next";
import Link from "next/link";
import { redirect } from "next/navigation";
import { orPage } from "@/lib/load";
import { sentence } from "@/lib/overview";
import { problemCode } from "@/lib/problem";
import { signedInApi } from "@/server/session";
import { Icon } from "@/ui/icons";
import { OrganizationHeader } from "@/ui/OrganizationHeader";
import { EmptyState, TimeAgo } from "@/ui/parts";

export const metadata: Metadata = { title: "Incidents" };

/** Every incident in the projects the caller can see (ADR-075). The API decides which those are. */
export default async function OrganizationIncidentsPage({ params, searchParams }: {
  params: Promise<{ id: string }>;
  searchParams: Promise<{ view?: string | string[]; cursor?: string | string[] }>;
}) {
  const { id } = await params;
  const query = await searchParams;
  const all = query.view === "all";
  const cursor = typeof query.cursor === "string" ? query.cursor : undefined;
  const home = `/organizations/${id}/incidents`;
  const base = all ? `${home}?view=all` : home;
  const api = await signedInApi();
  const result = await api.GET("/organizations/{organizationId}/incidents", {
    params: { path: { organizationId: id }, query: { unresolvedOnly: !all, limit: 30, cursor } },
  });
  if (cursor && problemCode(result.error) === "invalid_cursor") redirect(base);
  const incidents = orPage(result);
  const items = incidents.items ?? [];

  return (
    <>
      <OrganizationHeader api={api} id={id} active="incidents" />
      <div className="page-head"><h1>Incidents</h1></div>
      <p className="muted">From the active projects you can see. Open a project to report a new one.</p>
      {incidents.complete === false && (
        <p className="notice" role="status">
          This organization has more projects than this page covers. It shows only the incidents of the
          200 newest projects you can see.
        </p>
      )}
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
                  <Link className="row-title" href={`/projects/${incident.projectId}/incidents/${incident.id}`}>{incident.title}</Link>
                  <div className="row-meta">
                    {incident.key} - {sentence(incident.status)} -{" "}
                    <Link href={`/projects/${incident.projectId}/incidents`}>{incident.projectName}</Link>
                    {" - opened "}<TimeAgo iso={incident.openedAt} />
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
