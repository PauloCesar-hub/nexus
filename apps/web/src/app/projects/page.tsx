import Link from "next/link";
import { redirect } from "next/navigation";
import { orPage } from "@/lib/load";
import { problemCode } from "@/lib/problem";
import { signedInApi } from "@/server/session";

type Query = Promise<Record<string, string | string[] | undefined>>;

export default async function ProjectsPage({ searchParams }: { searchParams: Query }) {
  const query = await searchParams;
  const orgCursor = typeof query.orgCursor === "string" ? query.orgCursor : undefined;
  const projectCursor = typeof query.projectCursor === "string" ? query.projectCursor : undefined;
  const api = await signedInApi();
  const organizationPage = await api.GET("/organizations", {
    params: { query: { limit: 20, cursor: orgCursor } },
  });
  if (orgCursor && problemCode(organizationPage.error) === "invalid_cursor") redirect("/projects");
  const organizations = orPage(organizationPage);
  const items = organizations.items ?? [];
  const selected = items.find((org) => org.id === query.org) ?? items[0];

  function pageHref(org?: string, cursor?: string) {
    return `/projects?${new URLSearchParams({
      ...(orgCursor ? { orgCursor } : {}),
      ...(org ? { org } : {}),
      ...(cursor ? { projectCursor: cursor } : {}),
    })}`;
  }

  let projects;
  if (selected?.id) {
    const projectPage = await api.GET("/organizations/{organizationId}/projects", {
      params: {
        path: { organizationId: selected.id },
        query: { limit: 50, cursor: selected.id === query.org ? projectCursor : undefined },
      },
    });
    if (projectCursor && problemCode(projectPage.error) === "invalid_cursor") redirect(pageHref(selected.id));
    projects = orPage(projectPage);
  }

  return (
    <>
      <h1>Projects</h1>
      {items.length === 0 && !orgCursor && <p className="muted">You are not a member of any organization yet.</p>}
      {(items.length > 0 || orgCursor) && (
        <nav aria-label="Organizations">
          <ul>
            {items.map((org) => (
              <li key={org.id}>
                <Link href={pageHref(org.id)} aria-current={org.id === selected?.id ? "page" : undefined}>
                  {org.name}
                </Link>
              </li>
            ))}
          </ul>
          {orgCursor && <p><Link href="/projects">First organizations</Link></p>}
          {organizations.nextCursor && (
            <p><Link href={`/projects?${new URLSearchParams({ orgCursor: organizations.nextCursor })}`}>Next organizations</Link></p>
          )}
        </nav>
      )}
      {selected && projects && (
        <section>
          <h2>{selected.name}</h2>
          <ul>
            {(projects.items ?? []).map((project) => (
              <li key={project.id}>
                <Link href={`/projects/${project.id}`}>{project.key}</Link> {project.name}
                {project.archived && <span className="muted"> (archived)</span>}
              </li>
            ))}
          </ul>
          {(projects.items ?? []).length === 0 && <p className="muted">No projects.</p>}
          {projectCursor && <p><Link href={pageHref(selected.id)}>First projects</Link></p>}
          {projects.nextCursor && (
            <p><Link href={pageHref(selected.id, projects.nextCursor)}>Next projects</Link></p>
          )}
        </section>
      )}
    </>
  );
}
