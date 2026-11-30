import type { Metadata } from "next";
import { randomUUID } from "node:crypto";
import { DraftForm } from "@/lib/DraftForm";
import { orPage } from "@/lib/load";
import { signedInApi } from "@/server/session";
import { Breadcrumbs, EmptyState, LabelChip } from "@/ui/parts";
import { createLabel } from "./actions";

export const metadata: Metadata = { title: "Labels" };

export default async function LabelsPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  const api = await signedInApi();
  const [projectPage, labelPage] = await Promise.all([
    api.GET("/projects/{id}", { params: { path: { id } } }),
    api.GET("/projects/{projectId}/labels", { params: { path: { projectId: id } } }),
  ]);
  const project = orPage(projectPage);
  const labels = orPage(labelPage);
  return (
    <>
      <Breadcrumbs items={[{ label: project.name ?? "", href: `/projects/${id}` }, { label: "Labels" }]} />
      <div className="page-head"><h1>Labels</h1></div>
      <div className="box">
        {labels.length === 0 ? (
          <EmptyState icon="tag" title="No labels yet"><p>Labels group issues, like bug or design.</p></EmptyState>
        ) : (
          <ul className="label-list">
            {labels.map((label) => (
              <li key={label.id} className="row"><LabelChip name={label.name} color={label.color} /></li>
            ))}
          </ul>
        )}
      </div>
      {!project.archived && (
        <section className="card aside-form">
          <h2>New label</h2>
          <DraftForm key={id} action={createLabel} hidden={{ projectId: id }} initialKey={randomUUID()}
            submit="Create label"
            fields={[
              { name: "name", label: "Name", maxLength: 100, hint: "Only people who manage the project can create labels." },
              { name: "color", label: "Colour", type: "color", initial: "#5b5bd6" },
            ]} />
        </section>
      )}
    </>
  );
}
