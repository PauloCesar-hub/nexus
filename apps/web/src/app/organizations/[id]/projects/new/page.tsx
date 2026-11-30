import type { Metadata } from "next";
import { randomUUID } from "node:crypto";
import { createProject } from "@/app/projects/actions";
import { DraftForm } from "@/lib/DraftForm";
import { orPage } from "@/lib/load";
import { signedInApi } from "@/server/session";
import { Breadcrumbs } from "@/ui/parts";

export const metadata: Metadata = { title: "New project" };

export default async function NewProjectPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  const organization = orPage(await (await signedInApi()).GET("/organizations/{id}", { params: { path: { id } } }));
  return (
    <div className="narrow">
      <Breadcrumbs items={[
        { label: organization.name ?? "", href: `/projects?${new URLSearchParams({ org: id })}` },
        { label: "New project" },
      ]} />
      <h1>Create a project</h1>
      <p className="muted">A project holds issues. Its key starts every issue number, like KEY-1.</p>
      <div className="card">
        <DraftForm key={id} action={createProject} hidden={{ organizationId: id }} initialKey={randomUUID()}
          submit="Create project"
          fields={[
            { name: "name", label: "Name", maxLength: 150 },
            {
              name: "key", label: "Key", minLength: 2, maxLength: 10, pattern: "[A-Za-z][A-Za-z0-9]*",
              hint: "2 to 10 letters and digits, starting with a letter. It cannot be changed later.",
            },
            { name: "description", label: "Description (optional)", maxLength: 2000, optional: true },
            {
              name: "visibility", label: "Visible to", initial: "PRIVATE",
              options: [
                { value: "PRIVATE", label: "Project members, admins and owners" },
                { value: "ORGANIZATION", label: "Everyone in the organization" },
              ],
            },
          ]} />
      </div>
    </div>
  );
}
