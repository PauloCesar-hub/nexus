import type { Metadata } from "next";
import { orPage } from "@/lib/load";
import { signedInApi } from "@/server/session";
import { ProjectHeader } from "@/ui/ProjectHeader";
import { AskForm } from "./AskForm";

export const metadata: Metadata = { title: "Assistant" };

export default async function AssistantPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  const api = await signedInApi();
  const project = orPage(await api.GET("/projects/{id}", { params: { path: { id } } }));
  return (
    <>
      <ProjectHeader api={api} project={project} active="assistant" />
      <p className="muted">
        It answers about this project, using only what you can see, and it cannot change anything. Answers can be
        wrong: check them. Nexus does not keep the conversation, and reloading the page clears it.
      </p>
      <AskForm key={id} projectId={id} />
    </>
  );
}
