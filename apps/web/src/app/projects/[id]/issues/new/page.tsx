import type { Metadata } from "next";
import { randomUUID } from "node:crypto";
import { notFound } from "next/navigation";
import { orPage } from "@/lib/load";
import { signedInApi } from "@/server/session";
import { Breadcrumbs } from "@/ui/parts";
import { NewIssueForm } from "../../NewIssueForm";

export const metadata: Metadata = { title: "New issue" };

export default async function NewIssuePage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  const project = orPage(await (await signedInApi()).GET("/projects/{id}", { params: { path: { id } } }));
  if (project.archived) notFound();   // read-only: the API would refuse the issue
  return (
    <div className="narrow">
      <Breadcrumbs items={[{ label: project.name ?? "", href: `/projects/${id}` }, { label: "New issue" }]} />
      <h1>New issue</h1>
      <p className="muted">It starts in the backlog, with medium priority.</p>
      <div className="card"><NewIssueForm key={id} projectId={id} initialKey={randomUUID()} /></div>
    </div>
  );
}
