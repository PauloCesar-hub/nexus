import type { Metadata } from "next";
import { randomUUID } from "node:crypto";
import { createOrganization } from "@/app/projects/actions";
import { DraftForm } from "@/lib/DraftForm";
import { signedInApi } from "@/server/session";

export const metadata: Metadata = { title: "New organization" };

export default async function NewOrganizationPage() {
  await signedInApi();
  return (
    <div className="narrow">
      <h1>Create an organization</h1>
      <p className="muted">An organization holds your projects and the people who work on them.</p>
      <div className="card">
        <DraftForm action={createOrganization} initialKey={randomUUID()} submit="Create organization"
          fields={[
            { name: "name", label: "Name", maxLength: 150 },
            {
              name: "slug", label: "Short name", minLength: 3, maxLength: 63, pattern: "[A-Za-z0-9]+(-[A-Za-z0-9]+)*",
              hint: "3 to 63 letters, digits and single hyphens. It must be unique.",
            },
          ]} />
      </div>
    </div>
  );
}
