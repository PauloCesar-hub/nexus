import type { Metadata } from "next";
import Link from "next/link";
import { redirect } from "next/navigation";
import type { ReactNode } from "react";
import { labelOf } from "@/lib/issues";
import { orPage } from "@/lib/load";
import { deploymentTone, openTotal, sentence, statusBars, totalText } from "@/lib/overview";
import { signedInApi } from "@/server/session";
import { Icon } from "@/ui/icons";
import { Avatar, EmptyState, Priority, StatusIcon, TimeAgo } from "@/ui/parts";

export const metadata: Metadata = { title: "Dashboard" };

/**
 * One block's data, or null if it could not be read: the other blocks still show. The API
 * decides what each total may include (ADR-069); nothing is added up or filtered here.
 */
async function block<T>(request: Promise<{ data?: T; response: Response }>): Promise<T | null> {
  const result = await request.catch(() => null);
  if (result?.response.status === 401) redirect("/login");
  return result?.data ?? null;
}

export default async function DashboardPage({ searchParams }: { searchParams: Promise<{ org?: string | string[] }> }) {
  const { org } = await searchParams;
  const api = await signedInApi();
  const organizations = orPage(await api.GET("/organizations", { params: { query: { limit: 100 } } }));
  const items = organizations.items ?? [];
  const selected = items.find((item) => item.id === org) ?? items[0];
  if (!selected?.id) {
    return (
      <EmptyState icon="building" title="Welcome to Nexus">
        <p>You are not a member of any organization yet. Create one, or ask someone to add you to theirs.</p>
        <Link className="button" href="/organizations/new"><Icon name="plus" />New organization</Link>
      </EmptyState>
    );
  }

  const scope = { params: { path: { organizationId: selected.id } } };
  const [issues, incidents, deployments] = await Promise.all([
    block(api.GET("/organizations/{organizationId}/issue-overview", scope)),
    block(api.GET("/organizations/{organizationId}/incident-overview", scope)),
    block(api.GET("/organizations/{organizationId}/deployment-overview", scope)),
  ]);
  const incomplete = [issues, incidents, deployments].some((data) => data?.complete === false);
  const projects = `/projects?${new URLSearchParams({ org: selected.id })}`;

  return (
    <div className="with-side">
      <nav className="side-nav" aria-label="Organizations">
        <div className="side-title">
          <h2>Organizations</h2>
          <Link href="/organizations/new" aria-label="New organization" title="New organization"><Icon name="plus" /></Link>
        </div>
        <ul>
          {items.map((item) => (
            <li key={item.id}>
              <Link href={`/dashboard?${new URLSearchParams({ org: item.id ?? "" })}`}
                aria-current={item.id === selected.id ? "page" : undefined}>
                <Avatar name={item.name ?? ""} seed={item.id} />{item.name}
              </Link>
            </li>
          ))}
        </ul>
        {organizations.nextCursor && <p className="muted">These are the first 100. <Link href="/projects">See all</Link></p>}
      </nav>
      <div>
        <div className="page-head">
          <h1>{selected.name}</h1>
          <form className="find" action={`/organizations/${selected.id}/find`} role="search">
            <input name="key" required maxLength={20} placeholder="WEB-12" aria-label="Open an issue by its key" />
            <button type="submit" className="secondary">Open</button>
          </form>
          <Link className="button secondary" href={projects}><Icon name="project" />Projects</Link>
        </div>
        {incomplete && (
          <p className="notice" role="status">
            This organization has more projects than the dashboard covers. It shows only the 200 newest
            you can see, so totals marked with + are minimums.
          </p>
        )}

        <dl className="tiles">
          <Tile label="Open issues" value={issues && totalText(openTotal(issues.countsByStatus), issues.complete ?? false)} />
          <Tile label="Assigned to you" value={issues && totalText(issues.assignedTotal ?? 0, issues.complete ?? false)} />
          <Tile label="Unresolved incidents" alert={(incidents?.unresolved ?? 0) > 0}
            value={incidents && totalText(incidents.unresolved ?? 0, incidents.complete ?? false)} />
        </dl>

        <div className="panels">
          <div className="panel-stack">
            <Panel title="Assigned to you" loaded={issues !== null} empty={!issues?.assignedToMe?.length && "No open issues are assigned to you."}>
              <ul>{issues?.assignedToMe?.map((issue) => <IssueRow key={issue.id} issue={issue} />)}</ul>
            </Panel>

            <Panel title="Recently updated" loaded={issues !== null} empty={!issues?.recentlyUpdated?.length && "No issues yet."}>
              <ul>{issues?.recentlyUpdated?.map((issue) => <IssueRow key={issue.id} issue={issue} />)}</ul>
            </Panel>
          </div>

          <div className="panel-stack">
            <Panel title="Issues by status" loaded={issues !== null}>
              <ul className="bars">
                {statusBars(issues?.countsByStatus).map((bar) => (
                  <li key={bar.status} title={`${labelOf(bar.status)}: ${bar.count} (${bar.share}% of all issues)`}>
                    <span className="bar-label"><Icon name={bar.status as "TODO"} />{labelOf(bar.status)}</span>
                    <span className="bar-track" aria-hidden="true">
                      <span className="bar" style={{ width: `${bar.width}%` }} />
                    </span>
                    <span className="bar-value">{totalText(bar.count, issues?.complete ?? true)}</span>
                  </li>
                ))}
              </ul>
            </Panel>

            <Panel title="Unresolved incidents" loaded={incidents !== null}
              link={{ href: `/organizations/${selected.id}/incidents`, label: "See all" }}
              empty={!incidents?.newest?.length && "No unresolved incidents."}>
              <ul>
                {incidents?.newest?.map((incident) => (
                  <li key={incident.id} className="row">
                    <span className="tone" data-tone="bad"><Icon name="alert" /></span>
                    <div className="row-main">
                      <Link className="row-link" href={`/projects/${incident.projectId}/incidents/${incident.id}`}>{incident.title}</Link>
                      <div className="row-meta">
                        {incident.key} - {incident.severity} - {sentence(incident.status)} -{" "}
                        <Link href={`/projects/${incident.projectId}`}>{incident.projectName}</Link>
                        {" - "}<TimeAgo iso={incident.openedAt} />
                      </div>
                    </div>
                  </li>
                ))}
              </ul>
            </Panel>

            <Panel title="Latest deployments" note="Simulated" loaded={deployments !== null}
              empty={!deployments?.latest?.length && "No deployments yet."}>
              <ul>
                {deployments?.latest?.map((deployment) => (
                  <li key={deployment.id} className="row">
                    <span className="tone" data-tone={deploymentTone(deployment.status)}><Icon name="rocket" /></span>
                    <div className="row-main">
                      <Link className="row-link" href={`/projects/${deployment.projectId}/deployments/${deployment.id}`}>{deployment.release}</Link>{" "}
                      to {deployment.environmentName}
                      <div className="row-meta">
                        {sentence(deployment.status)} -{" "}
                        <Link href={`/projects/${deployment.projectId}`}>{deployment.projectName}</Link>
                        {" - "}<TimeAgo iso={deployment.createdAt} />
                      </div>
                    </div>
                  </li>
                ))}
              </ul>
            </Panel>
          </div>
        </div>
      </div>
    </div>
  );
}

function Tile({ label, value, alert = false }: { label: string; value: string | null; alert?: boolean }) {
  return (
    <div className="tile">
      <dt>{alert && <span className="tone" data-tone="bad"><Icon name="alert" /></span>}{label}</dt>
      <dd>{value ?? <span className="muted">Unavailable</span>}</dd>
    </div>
  );
}

/** "Could not be read" and "there is nothing" never look the same. */
function Panel({ title, note, link, loaded, empty, children }: {
  title: string; note?: string; link?: { href: string; label: string }; loaded: boolean; empty?: string | false; children: ReactNode;
}) {
  return (
    <section className="box panel">
      <div className="box-head">
        <h2>{title}</h2>{note && <span className="badge">{note}</span>}
        {link && <Link className="push" href={link.href}>{link.label}<span className="sr-only">: {title}</span></Link>}
      </div>
      {!loaded
        ? <p className="panel-text error" role="alert">This could not be loaded. Reload the page to try again.</p>
        : empty ? <p className="panel-text muted">{empty}</p> : children}
    </section>
  );
}

type Row = {
  id?: string; key?: string; title?: string; status?: string; priority?: string; projectName?: string; updatedAt?: string;
};

function IssueRow({ issue }: { issue: Row }) {
  return (
    <li className="row">
      <StatusIcon status={issue.status} />
      <div className="row-main">
        <Link className="row-link" href={`/issues/${issue.id}`}>{issue.title}</Link>
        <div className="row-meta">{issue.key} - {issue.projectName} - updated <TimeAgo iso={issue.updatedAt} /></div>
      </div>
      <div className="row-end"><Priority value={issue.priority} /></div>
    </li>
  );
}
