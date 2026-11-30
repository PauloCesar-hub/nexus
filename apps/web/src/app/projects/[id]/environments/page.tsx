import type { Metadata } from "next";
import { randomUUID } from "node:crypto";
import Link from "next/link";
import { ActionButton } from "@/lib/ActionButton";
import { ChangeForm } from "@/lib/ChangeForm";
import { DraftForm } from "@/lib/DraftForm";
import { orPage } from "@/lib/load";
import { TIERS } from "@/lib/operations";
import { sentence } from "@/lib/overview";
import { signedInApi } from "@/server/session";
import { Icon } from "@/ui/icons";
import { EmptyState } from "@/ui/parts";
import { ProjectHeader } from "@/ui/ProjectHeader";
import { createEnvironment, setEnvironmentArchived, updateEnvironment } from "./actions";

export const metadata: Metadata = { title: "Environments" };

export default async function EnvironmentsPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  const api = await signedInApi();
  const [projectPage, environmentPage] = await Promise.all([
    api.GET("/projects/{id}", { params: { path: { id } } }),
    api.GET("/projects/{projectId}/environments", {
      params: { path: { projectId: id }, query: { includeArchived: true } },
    }),
  ]);
  const project = orPage(projectPage);
  const environments = orPage(environmentPage);

  return (
    <>
      <ProjectHeader api={api} project={project} active="environments" />
      <p className="notice">
        Deployments are <strong>simulated</strong>: the steps and history are real, but nothing is deployed anywhere.
      </p>
      <div className="box">
        {environments.length === 0 ? (
          <EmptyState icon="rocket" title="No environments yet"><p>Create staging or production to start.</p></EmptyState>
        ) : (
          <ul>
            {environments.map((environment) => (
              <li key={environment.id} className="row">
                <span className="muted"><Icon name="rocket" /></span>
                <div className="row-main">
                  <Link className="row-title" href={`/projects/${id}/environments/${environment.id}`}>{environment.name}</Link>
                  <span className="badge">{sentence(environment.tier)}</span>
                  {environment.archived && <> <span className="badge">Archived</span></>}
                </div>
                {!project.archived && environment.id && (
                  <details className="row-edit">
                    <summary>Edit</summary>
                    {!environment.archived && (
                      <ChangeForm key={environment.version} inline submit="Save"
                        action={updateEnvironment.bind(null, id, environment.id, environment.version ?? 0)}
                        fields={[
                          { name: "name", label: "Name", value: environment.name ?? "", maxLength: 40 },
                          { name: "tier", label: "Tier", value: environment.tier ?? "", options: TIERS },
                        ]} />
                    )}
                    <ActionButton key={String(environment.archived)} danger={!environment.archived}
                      confirm={environment.archived ? "Restore it?" : "Archive it? Its history stays."}
                      action={setEnvironmentArchived.bind(null, id, environment.id, !environment.archived)}>
                      {environment.archived ? "Restore" : "Archive"}
                    </ActionButton>
                  </details>
                )}
              </li>
            ))}
          </ul>
        )}
      </div>
      {!project.archived && (
        <section className="card aside-form">
          <h2>New environment</h2>
          <DraftForm key={id} action={createEnvironment} hidden={{ projectId: id }} initialKey={randomUUID()}
            submit="Create environment"
            fields={[
              {
                name: "name", label: "Name", maxLength: 40, pattern: "[a-z0-9][a-z0-9\\-]*",
                hint: "Lower-case letters, digits and hyphens. Only people who manage the project can create it.",
              },
              { name: "tier", label: "Tier", initial: "STAGING", options: TIERS,
                hint: "Only people who manage the project can deploy to production." },
            ]} />
        </section>
      )}
    </>
  );
}
