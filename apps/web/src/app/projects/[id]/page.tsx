import { randomUUID } from "node:crypto";
import Link from "next/link";
import { orPage } from "@/lib/load";
import { signedInApi } from "@/server/session";
import { LiveRefresh } from "./LiveRefresh";
import { NewIssueForm } from "./NewIssueForm";

export default async function ProjectPage({
  params,
  searchParams,
}: {
  params: Promise<{ id: string }>;
  searchParams: Promise<{ q?: string | string[]; cursor?: string | string[] }>;
}) {
  const { id } = await params;
  const query = await searchParams;
  const q = typeof query.q === "string" ? query.q : undefined;
  const cursor = typeof query.cursor === "string" ? query.cursor : undefined;
  const api = await signedInApi();
  const project = orPage(await api.GET("/projects/{id}", { params: { path: { id } } }));
  const issues = orPage(
    await api.GET("/projects/{projectId}/issues", {
      params: { path: { projectId: id }, query: { q: q || undefined, cursor: cursor || undefined, limit: 50 } },
    }),
  );
  return (
    <>
      <h1>
        {project.key} - {project.name}
      </h1>
      {project.description && <p>{project.description}</p>}
      <LiveRefresh projectId={id} />
      <form>
        <input name="q" defaultValue={q} placeholder="Search title and description" maxLength={200} />{" "}
        <button type="submit">Search</button>
      </form>
      <table>
        <thead>
          <tr><th>Key</th><th>Title</th><th>Status</th><th>Priority</th></tr>
        </thead>
        <tbody>
          {(issues.items ?? []).map((i) => (
            <tr key={i.id}>
              <td><Link href={`/issues/${i.id}`}>{i.key}</Link></td>
              <td>{i.title}</td>
              <td>{i.status}</td>
              <td>{i.priority}</td>
            </tr>
          ))}
        </tbody>
      </table>
      {(issues.items ?? []).length === 0 && <p className="muted">No issues.</p>}
      {issues.nextCursor && (
        <p>
          <Link href={`?${new URLSearchParams({ ...(q ? { q } : {}), cursor: issues.nextCursor })}`}>Next page</Link>
        </p>
      )}
      {!project.archived && (
        <>
          <h2>New issue</h2>
          <NewIssueForm key={id} projectId={id} initialKey={randomUUID()} />
        </>
      )}
    </>
  );
}
