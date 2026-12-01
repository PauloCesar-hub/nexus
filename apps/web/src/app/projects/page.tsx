import type { Metadata } from "next";
import Link from "next/link";
import { redirect } from "next/navigation";
import { orPage } from "@/lib/load";
import { problemCode } from "@/lib/problem";
import { signedInApi } from "@/server/session";
import { Icon } from "@/ui/icons";
import { Avatar, EmptyState, TimeAgo } from "@/ui/parts";

export const metadata: Metadata = { title: "Projects" };

type Query = Promise<Record<string, string | string[] | undefined>>;

export default async function ProjectsPage({ searchParams }: { searchParams: Query }) {
  const query = await searchParams;
  const orgCursor = typeof query.orgCursor === "string" ? query.orgCursor : undefined;
  const q = typeof query.q === "string" ? query.q.trim().slice(0, 100) : "";   // the API's limit
  const archived = query.view === "archived";
  const projectCursor = typeof query.projectCursor === "string" ? query.projectCursor : undefined;
  const api = await signedInApi();
  const organizationPage = await api.GET("/organizations", {
    params: { query: { limit: 20, cursor: orgCursor } },
  });
  if (orgCursor && problemCode(organizationPage.error) === "invalid_cursor") redirect("/projects");
  const organizations = orPage(organizationPage);
  const items = organizations.items ?? [];
  const selected = items.find((org) => org.id === query.org) ?? items[0];

  /** With `filters`, keeps the search. Another organization starts without one. */
  function pageHref(org?: string, filters?: { q: string; archived: boolean }, cursor?: string) {
    return `/projects?${new URLSearchParams({
      ...(orgCursor ? { orgCursor } : {}),
      ...(org ? { org } : {}),
      ...(filters?.q ? { q: filters.q } : {}),
      ...(filters?.archived ? { view: "archived" } : {}),
      ...(cursor ? { projectCursor: cursor } : {}),
    })}`;
  }

  let projects;
  if (selected?.id) {
    const projectPage = await api.GET("/organizations/{organizationId}/projects", {
      params: {
        path: { organizationId: selected.id },
        query: {
          archived, q: q || undefined, limit: 50, cursor: selected.id === query.org ? projectCursor : undefined,
        },
      },
    });
    if (projectCursor && problemCode(projectPage.error) === "invalid_cursor") redirect(pageHref(selected.id, { q, archived }));
    projects = orPage(projectPage);
  }

  if (items.length === 0 && !orgCursor) {
    return (
      <EmptyState icon="building" title="Welcome to Nexus">
        <p>You are not a member of any organization yet. Create one, or ask someone to add you to theirs.</p>
        <Link className="button" href="/organizations/new"><Icon name="plus" />New organization</Link>
      </EmptyState>
    );
  }

  return (
    <div className="with-side">
      <nav className="side-nav" aria-label="Organizations">
        <div className="side-title">
          <h2>Organizations</h2>
          <Link href="/organizations/new" aria-label="New organization" title="New organization"><Icon name="plus" /></Link>
        </div>
        <ul>
          {items.map((org) => (
            <li key={org.id}>
              <Link href={pageHref(org.id)} aria-current={org.id === selected?.id ? "page" : undefined}>
                <Avatar name={org.name ?? ""} seed={org.id} />{org.name}
              </Link>
            </li>
          ))}
        </ul>
        {orgCursor && <p><Link href="/projects">First organizations</Link></p>}
        {organizations.nextCursor && (
          <p><Link href={`/projects?${new URLSearchParams({ orgCursor: organizations.nextCursor })}`}>Next organizations</Link></p>
        )}
      </nav>
      {selected && projects && (
        <section>
          <div className="page-head">
            <h1>{selected.name}</h1>
            <Link className="button secondary" href={`/organizations/${selected.id}/members`}>
              <Icon name="people" />Members
            </Link>
            <Link className="button" href={`/organizations/${selected.id}/projects/new`}>
              <Icon name="plus" />New project
            </Link>
          </div>
          {/* key: after following a link, the field shows that link's search */}
          <form className="filters" role="search" key={`${selected.id}-${archived}-${q}`}>
            {orgCursor && <input type="hidden" name="orgCursor" value={orgCursor} />}
            <input type="hidden" name="org" value={selected.id} />
            {archived && <input type="hidden" name="view" value="archived" />}
            <input name="q" type="search" defaultValue={q} maxLength={100} placeholder="Find by name or key"
              aria-label="Find a project by name or key" />
            <button type="submit" className="secondary"><Icon name="search" />Search</button>
          </form>
          <div className="box">
            <div className="box-head">
              <nav className="tabs" aria-label="Projects to show">
                <Link href={pageHref(selected.id, { q, archived: false })} aria-current={archived ? undefined : "page"}>Active</Link>
                <Link href={pageHref(selected.id, { q, archived: true })} aria-current={archived ? "page" : undefined}>Archived</Link>
              </nav>
            </div>
            {(projects.items ?? []).length === 0 ? (
              q ? (
                <EmptyState icon="search" title={`No ${archived ? "archived" : "active"} project matches`}>
                  <p><Link href={pageHref(selected.id, { q: "", archived })}>Clear the search</Link></p>
                </EmptyState>
              ) : archived ? (
                <EmptyState icon="project" title="No archived projects" />
              ) : (
                <EmptyState icon="project" title="No active projects"><p>No projects yet, or all of them are archived.</p></EmptyState>
              )
            ) : (
              <ul className="project-list">
                {(projects.items ?? []).map((project) => (
                  <li key={project.id} className="row">
                    <span className="muted"><Icon name={project.visibility === "PRIVATE" ? "lock" : "project"} /></span>
                    <div className="row-main">
                      <Link className="row-title" href={`/projects/${project.id}`}>{project.name}</Link>
                      <span className="badge">{project.key}</span>{" "}
                      <span className="badge">{project.visibility === "PRIVATE" ? "Private" : "Organization"}</span>
                      {project.archived && <> <span className="badge">Archived</span></>}
                      {project.description && <div className="muted">{project.description}</div>}
                      <div className="row-meta">Created <TimeAgo iso={project.createdAt} /></div>
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </div>
          <div className="pager">
            {projectCursor && <Link href={pageHref(selected.id, { q, archived })}>First projects</Link>}
            {projects.nextCursor && <Link href={pageHref(selected.id, { q, archived }, projects.nextCursor)}>Next projects</Link>}
          </div>
        </section>
      )}
    </div>
  );
}
