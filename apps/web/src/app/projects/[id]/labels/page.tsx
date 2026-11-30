import type { Metadata } from "next";
import { randomUUID } from "node:crypto";
import { ActionButton } from "@/lib/ActionButton";
import { ChangeForm } from "@/lib/ChangeForm";
import { DraftForm } from "@/lib/DraftForm";
import { orPage } from "@/lib/load";
import { signedInApi } from "@/server/session";
import { safeColor } from "@/lib/format";
import { EmptyState, LabelChip } from "@/ui/parts";
import { ProjectHeader } from "@/ui/ProjectHeader";
import { createLabel, deleteLabel, updateLabel } from "./actions";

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
      <ProjectHeader api={api} project={project} active="labels" />
      <div className="box">
        {labels.length === 0 ? (
          <EmptyState icon="tag" title="No labels yet"><p>Labels group issues, like bug or design.</p></EmptyState>
        ) : (
          <ul className="label-list">
            {labels.map((label) => (
              <li key={label.id} className="row">
                <div className="row-main"><LabelChip name={label.name} color={label.color} /></div>
                {!project.archived && label.id && (
                  <details className="row-edit">
                    <summary>Edit</summary>
                    <ChangeForm key={`${label.name}/${label.color}`} inline submit="Save"
                      action={updateLabel.bind(null, id, label.id)}
                      fields={[
                        { name: "name", label: "Name", value: label.name ?? "", maxLength: 100 },
                        { name: "color", label: "Colour", type: "color", value: safeColor(label.color) ?? "#999999" },
                      ]} />
                    <ActionButton danger confirm="Delete it and take it off every issue?"
                      action={deleteLabel.bind(null, id, label.id)}>Delete</ActionButton>
                  </details>
                )}
              </li>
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
