import type { Metadata } from "next";
import Link from "next/link";
import { redirect } from "next/navigation";
import { ActionButton } from "@/lib/ActionButton";
import { orPage } from "@/lib/load";
import { problemCode } from "@/lib/problem";
import { signedInApi } from "@/server/session";
import { EmptyState, StatusIcon } from "@/ui/parts";
import { ProjectHeader } from "@/ui/ProjectHeader";
import { restoreIssue } from "./actions";

export const metadata: Metadata = { title: "Trash" };

export default async function TrashPage({ params, searchParams }: {
  params: Promise<{ id: string }>; searchParams: Promise<{ cursor?: string | string[] }>;
}) {
  const { id } = await params;
  const query = await searchParams;
  const cursor = typeof query.cursor === "string" ? query.cursor : undefined;
  const api = await signedInApi();
  const project = orPage(await api.GET("/projects/{id}", { params: { path: { id } } }));
  const result = await api.GET("/projects/{projectId}/issues/trash", {
    params: { path: { projectId: id }, query: { limit: 50, cursor } },
  });
  if (cursor && problemCode(result.error) === "invalid_cursor") redirect(`/projects/${id}/trash`);
  const refused = problemCode(result.error) === "forbidden";
  const trash = refused ? { items: [], nextCursor: undefined } : orPage(result);
  const items = trash.items ?? [];

  return (
    <>
      <ProjectHeader api={api} project={project} active="settings" page="Trash" />
      <div className="box">
        {refused || items.length === 0 ? (
          <EmptyState icon={refused ? "lock" : "trash"}
            title={refused ? "Only people who manage the project can see its trash" : "The trash is empty"} />
        ) : (
          <ul>
            {items.map((issue) => (
              <li key={issue.id} className="row">
                <StatusIcon status={issue.status} />
                <div className="row-main"><strong>{issue.title}</strong><div className="row-meta">{issue.key}</div></div>
                {!project.archived && (
                  <ActionButton action={restoreIssue.bind(null, issue.id ?? "", issue.version ?? 0)}>Restore</ActionButton>
                )}
              </li>
            ))}
          </ul>
        )}
      </div>
      <div className="pager">
        {cursor && <Link href={`/projects/${id}/trash`}>First page</Link>}
        {trash.nextCursor && <Link href={`?${new URLSearchParams({ cursor: trash.nextCursor })}`}>Next page</Link>}
      </div>
    </>
  );
}
