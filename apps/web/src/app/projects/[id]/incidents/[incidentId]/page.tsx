import type { Metadata } from "next";
import { randomUUID } from "node:crypto";
import Link from "next/link";
import { redirect } from "next/navigation";
import { ActionButton } from "@/lib/ActionButton";
import { DraftForm } from "@/lib/DraftForm";
import { orPage } from "@/lib/load";
import { sentence } from "@/lib/overview";
import { problemCode } from "@/lib/problem";
import { memberNames } from "@/server/people";
import { signedInApi } from "@/server/session";
import { Icon } from "@/ui/icons";
import { TimeAgo } from "@/ui/parts";
import { ProjectHeader } from "@/ui/ProjectHeader";
import { addIncidentNote, changeIncidentStatus } from "../actions";

export const metadata: Metadata = { title: "Incident" };

export default async function IncidentPage({ params, searchParams }: {
  params: Promise<{ id: string; incidentId: string }>; searchParams: Promise<{ cursor?: string | string[] }>;
}) {
  const { id, incidentId } = await params;
  const query = await searchParams;
  const cursor = typeof query.cursor === "string" ? query.cursor : undefined;
  const base = `/projects/${id}/incidents/${incidentId}`;
  const api = await signedInApi();
  const path = { projectId: id, incidentId };
  const [projectPage, incidentPage, timelinePage] = await Promise.all([
    api.GET("/projects/{id}", { params: { path: { id } } }),
    api.GET("/projects/{projectId}/incidents/{incidentId}", { params: { path } }),
    api.GET("/projects/{projectId}/incidents/{incidentId}/timeline", { params: { path, query: { limit: 100, cursor } } }),
  ]);
  const project = orPage(projectPage);
  const incident = orPage(incidentPage);
  if (cursor && problemCode(timelinePage.error) === "invalid_cursor") redirect(base);
  const timeline = orPage(timelinePage);
  const names = await memberNames(api, project.organizationId);
  const who = (actorId?: string) => (actorId ? names.get(actorId) || "Someone" : "Nexus");

  return (
    <>
      <ProjectHeader api={api} project={project} active="incidents" page={incident.key} />
      <div className="sub-head">
        <span className="tone" data-tone={incident.status === "RESOLVED" ? "good" : "bad"}><Icon name="alert" /></span>
        <h2>{incident.title}</h2>
        <span className="badge severity" data-severity={incident.severity}>{incident.severity}</span>
        <span className="badge">{sentence(incident.status)}</span>
      </div>
      <p className="muted">
        {incident.key} - {sentence(incident.source)} - opened <TimeAgo iso={incident.openedAt} />
        {incident.environmentId && (
          <> - <Link href={`/projects/${id}/environments/${incident.environmentId}`}>environment</Link></>
        )}
      </p>
      {!project.archived && (incident.allowedTransitions ?? []).length > 0 && (
        <div className="transitions" role="group" aria-label="Change the status">
          {/* The API says which changes are allowed (ADR-040). Resolving is final, so it asks first. */}
          {(incident.allowedTransitions ?? []).map((status) => (
            <ActionButton key={`${status}-${incident.version}`}
              confirm={status === "RESOLVED" ? "Resolve it? It cannot be reopened." : undefined}
              action={changeIncidentStatus.bind(null, id, incidentId, status, incident.version ?? 0)}>
              Mark as {sentence(status).toLowerCase()}
            </ActionButton>
          ))}
        </div>
      )}
      <div className="box spaced">
        <div className="box-head"><h2>Timeline</h2></div>
        <ol className="timeline">
          {(timeline.items ?? []).map((entry) => (
            <li key={entry.id}>
              <strong>{who(entry.actorId)}</strong>{" "}
              {entry.kind === "STATUS_CHANGED"
                ? `changed the status from ${sentence(entry.from)} to ${sentence(entry.to)}`
                : entry.kind === "OPENED" ? "opened the incident" : "added a note"}
              {entry.metricValue !== undefined && entry.metricValue !== null && ` (value ${entry.metricValue})`}{" "}
              <span className="muted"><TimeAgo iso={entry.at} /></span>
              {entry.note && <div className="timeline-note">{entry.note}</div>}
            </li>
          ))}
        </ol>
      </div>
      <div className="pager">
        {cursor && <Link href={base}>Start</Link>}
        {timeline.nextCursor && (
          <Link href={`${base}?${new URLSearchParams({ cursor: timeline.nextCursor })}`}>Later entries</Link>
        )}
      </div>
      {!project.archived && (
        <section className="card aside-form">
          <h2>Add a note</h2>
          <DraftForm key={incidentId} action={addIncidentNote} hidden={{ projectId: id, incidentId }}
            initialKey={randomUUID()} submit="Add note"
            fields={[{ name: "text", label: "Note", multiline: true, maxLength: 5000, hint: "Plain text. Notes cannot be changed later." }]} />
        </section>
      )}
    </>
  );
}
