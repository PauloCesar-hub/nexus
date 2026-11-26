import Link from "next/link";
import { orPage } from "@/lib/load";
import { signedInApi } from "@/server/session";

/** Every organization of the caller, each with its (first page of) projects. */
export default async function ProjectsPage() {
  const api = await signedInApi();
  const organizations = orPage(await api.GET("/organizations", { params: { query: { limit: 50 } } }));
  const sections = await Promise.all(
    (organizations.items ?? []).map(async (org) => ({
      org,
      projects: orPage(
        await api.GET("/organizations/{organizationId}/projects", {
          params: { path: { organizationId: org.id! }, query: { limit: 100 } },
        }),
      ),
    })),
  );
  return (
    <>
      <h1>Projects</h1>
      {sections.length === 0 && <p className="muted">You are not a member of any organization yet.</p>}
      {sections.map(({ org, projects }) => (
        <section key={org.id}>
          <h2>{org.name}</h2>
          <ul>
            {(projects.items ?? []).map((p) => (
              <li key={p.id}>
                <Link href={`/projects/${p.id}`}>{p.key}</Link> {p.name}
                {p.archived && <span className="muted"> (archived)</span>}
              </li>
            ))}
          </ul>
        </section>
      ))}
    </>
  );
}
