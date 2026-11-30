import type { Metadata } from "next";
import Link from "next/link";
import { notFound, redirect } from "next/navigation";
import { orPage } from "@/lib/load";
import { sentence } from "@/lib/overview";
import { problemCode } from "@/lib/problem";
import { signedInApi } from "@/server/session";
import { EmptyState, TimeAgo } from "@/ui/parts";
import { ProjectHeader } from "@/ui/ProjectHeader";

export const metadata: Metadata = { title: "Automation runs" };

export default async function AutomationRunsPage({ params, searchParams }: {
  params: Promise<{ id: string; automationId: string }>; searchParams: Promise<{ cursor?: string | string[] }>;
}) {
  const { id, automationId } = await params;
  const query = await searchParams;
  const cursor = typeof query.cursor === "string" ? query.cursor : undefined;
  const base = `/projects/${id}/automation/${automationId}`;
  const api = await signedInApi();
  const [projectPage, automationPage, runPage] = await Promise.all([
    api.GET("/projects/{id}", { params: { path: { id } } }),
    api.GET("/projects/{projectId}/automations", { params: { path: { projectId: id } } }),
    api.GET("/projects/{projectId}/automations/{automationId}/runs", {
      params: { path: { projectId: id, automationId }, query: { limit: 30, cursor } },
    }),
  ]);
  const project = orPage(projectPage);
  const automation = orPage(automationPage).find((item) => item.id === automationId);
  if (!automation) notFound();
  if (cursor && problemCode(runPage.error) === "invalid_cursor") redirect(base);
  const runs = orPage(runPage);
  const items = runs.items ?? [];

  return (
    <>
      <ProjectHeader api={api} project={project} active="automation" page={automation.name} />
      <div className="box">
        <div className="box-head"><h2>Runs</h2></div>
        {items.length === 0 ? <EmptyState icon="automation" title="It has not run yet" /> : (
          <ul>
            {items.map((run) => (
              <li key={run.id} className="row">
                <div className="row-main">
                  <strong>{sentence(run.outcome)}</strong>{run.reason && <> - {sentence(run.reason)}</>}
                  <div className="row-meta"><TimeAgo iso={run.at} /></div>
                </div>
                {run.incidentId && <Link href={`/projects/${id}/incidents/${run.incidentId}`}>Open the incident</Link>}
              </li>
            ))}
          </ul>
        )}
      </div>
      <div className="pager">
        {cursor && <Link href={base}>Newest</Link>}
        {runs.nextCursor && <Link href={`${base}?${new URLSearchParams({ cursor: runs.nextCursor })}`}>Older</Link>}
      </div>
    </>
  );
}
