import type { Metadata } from "next";
import Link from "next/link";
import { ActionButton } from "@/lib/ActionButton";
import { orPage } from "@/lib/load";
import { isFinished } from "@/lib/operations";
import { deploymentTone, sentence } from "@/lib/overview";
import { memberNames } from "@/server/people";
import { signedInApi } from "@/server/session";
import { Icon } from "@/ui/icons";
import { TimeAgo } from "@/ui/parts";
import { ProjectHeader } from "@/ui/ProjectHeader";
import { cancelDeployment } from "../../environments/actions";
import { RefreshWhileRunning } from "./RefreshWhileRunning";

export const metadata: Metadata = { title: "Deployment" };

export default async function DeploymentPage({ params }: { params: Promise<{ id: string; deploymentId: string }> }) {
  const { id, deploymentId } = await params;
  const api = await signedInApi();
  const [projectPage, deploymentPage] = await Promise.all([
    api.GET("/projects/{id}", { params: { path: { id } } }),
    api.GET("/projects/{projectId}/deployments/{deploymentId}", { params: { path: { projectId: id, deploymentId } } }),
  ]);
  const project = orPage(projectPage);
  const { deployment, timeline } = orPage(deploymentPage);
  const names = await memberNames(api, project.organizationId);
  const running = !isFinished(deployment?.status);

  return (
    <>
      <ProjectHeader api={api} project={project} active="environments" page={deployment?.release} />
      <div className="sub-head">
        <span className="tone" data-tone={deploymentTone(deployment?.status)}><Icon name="rocket" /></span>
        <h2>{deployment?.release}</h2>
        <span className="badge">{sentence(deployment?.status)}</span>
        <span className="badge">Simulated</span>
      </div>
      <p className="muted">
        Requested by {names.get(deployment?.requestedBy ?? "") || "someone"} <TimeAgo iso={deployment?.createdAt} />.{" "}
        <Link href={`/projects/${id}/environments/${deployment?.environmentId}`}>Open the environment</Link>
      </p>
      {deployment?.failedStep && <p className="error">It failed at: {sentence(deployment.failedStep)}.</p>}
      {running && (
        <>
          <RefreshWhileRunning />
          <p>
            <ActionButton danger confirm="Cancel this deployment?" action={cancelDeployment.bind(null, id, deploymentId)}>
              Cancel deployment
            </ActionButton>
          </p>
        </>
      )}
      <div className="box">
        <div className="box-head"><h2>Timeline</h2></div>
        <ol className="timeline">
          {(timeline ?? []).map((step, index) => (
            <li key={index}><strong>{sentence(step.to)}</strong> <span className="muted"><TimeAgo iso={step.at} /></span></li>
          ))}
        </ol>
      </div>
    </>
  );
}
