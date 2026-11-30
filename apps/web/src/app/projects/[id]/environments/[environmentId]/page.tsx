import type { Metadata } from "next";
import { randomUUID } from "node:crypto";
import Link from "next/link";
import { redirect } from "next/navigation";
import { DraftForm } from "@/lib/DraftForm";
import { orPage } from "@/lib/load";
import { deploymentTone, sentence } from "@/lib/overview";
import { problemCode } from "@/lib/problem";
import { signedInApi } from "@/server/session";
import { Icon } from "@/ui/icons";
import { EmptyState, TimeAgo } from "@/ui/parts";
import { ProjectHeader } from "@/ui/ProjectHeader";
import { requestDeployment } from "../actions";

export const metadata: Metadata = { title: "Environment" };

export default async function EnvironmentPage({ params, searchParams }: {
  params: Promise<{ id: string; environmentId: string }>; searchParams: Promise<{ cursor?: string | string[] }>;
}) {
  const { id, environmentId } = await params;
  const query = await searchParams;
  const cursor = typeof query.cursor === "string" ? query.cursor : undefined;
  const api = await signedInApi();
  const path = { projectId: id, environmentId };
  const [projectPage, environmentPage, deploymentPage] = await Promise.all([
    api.GET("/projects/{id}", { params: { path: { id } } }),
    api.GET("/projects/{projectId}/environments/{environmentId}", { params: { path } }),
    api.GET("/projects/{projectId}/environments/{environmentId}/deployments", {
      params: { path, query: { limit: 30, cursor } },
    }),
  ]);
  const project = orPage(projectPage);
  const environment = orPage(environmentPage);
  const base = `/projects/${id}/environments/${environmentId}`;
  if (cursor && problemCode(deploymentPage.error) === "invalid_cursor") redirect(base);
  const deployments = orPage(deploymentPage);
  const items = deployments.items ?? [];

  return (
    <>
      <ProjectHeader api={api} project={project} active="environments" page={environment.name} />
      <div className="sub-head">
        <h2>{environment.name}</h2>
        <span className="badge">{sentence(environment.tier)}</span>
        {environment.archived && <span className="badge">Archived</span>}
      </div>
      {!project.archived && !environment.archived && (
        <section className="card aside-form">
          <h2>Deploy a release</h2>
          <DraftForm key={environmentId} action={requestDeployment} hidden={{ projectId: id, environmentId }}
            initialKey={randomUUID()} submit="Deploy (simulated)"
            fields={[{
              name: "release", label: "Release", maxLength: 100, pattern: "[A-Za-z0-9][A-Za-z0-9._+\\-]*",
              hint: "For example 1.4.2. One deployment runs at a time in each environment.",
            }]} />
        </section>
      )}
      <div className="box spaced">
        <div className="box-head"><h2>Deployments</h2><span className="badge">Simulated</span></div>
        {items.length === 0 ? <EmptyState icon="rocket" title="No deployments yet" /> : (
          <ul>
            {items.map((deployment) => (
              <li key={deployment.id} className="row">
                <span className="tone" data-tone={deploymentTone(deployment.status)}><Icon name="rocket" /></span>
                <div className="row-main">
                  <Link className="row-title" href={`/projects/${id}/deployments/${deployment.id}`}>{deployment.release}</Link>
                  <div className="row-meta">{sentence(deployment.status)} - requested <TimeAgo iso={deployment.createdAt} /></div>
                </div>
              </li>
            ))}
          </ul>
        )}
      </div>
      <div className="pager">
        {cursor && <Link href={base}>Newest</Link>}
        {deployments.nextCursor && (
          <Link href={`${base}?${new URLSearchParams({ cursor: deployments.nextCursor })}`}>Older</Link>
        )}
      </div>
    </>
  );
}
