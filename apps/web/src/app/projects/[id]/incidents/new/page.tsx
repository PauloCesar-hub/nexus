import type { Metadata } from "next";
import { randomUUID } from "node:crypto";
import { notFound } from "next/navigation";
import { DraftForm } from "@/lib/DraftForm";
import { orPage } from "@/lib/load";
import { SEVERITIES } from "@/lib/operations";
import { signedInApi } from "@/server/session";
import { ProjectHeader } from "@/ui/ProjectHeader";
import { openIncident } from "../actions";

export const metadata: Metadata = { title: "New incident" };

export default async function NewIncidentPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  const api = await signedInApi();
  const [projectPage, environmentPage] = await Promise.all([
    api.GET("/projects/{id}", { params: { path: { id } } }),
    api.GET("/projects/{projectId}/environments", { params: { path: { projectId: id } } }),
  ]);
  const project = orPage(projectPage);
  const environments = orPage(environmentPage);
  if (project.archived) notFound();   // read-only: the API would refuse it
  return (
    <>
      <ProjectHeader api={api} project={project} active="incidents" page="New incident" />
      <div className="card narrow">
        <DraftForm key={id} action={openIncident} hidden={{ projectId: id }} initialKey={randomUUID()}
          submit="Open incident"
          fields={[
            { name: "title", label: "What is happening?", maxLength: 200 },
            { name: "severity", label: "Severity", initial: "SEV3", options: SEVERITIES },
            {
              name: "environmentId", label: "Environment", optional: true,
              options: [
                { value: "", label: "None in particular" },
                ...environments.map((environment) => ({ value: environment.id ?? "", label: environment.name ?? "" })),
              ],
            },
          ]} />
      </div>
    </>
  );
}
