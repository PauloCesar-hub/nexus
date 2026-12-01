import type { Metadata } from "next";
import { orPage } from "@/lib/load";
import { githubName } from "@/lib/repository";
import { signedInApi } from "@/server/session";
import { ProjectHeader } from "@/ui/ProjectHeader";
import { ImportForm } from "./ImportForm";

export const metadata: Metadata = { title: "Import issues" };

export default async function ImportPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  const api = await signedInApi();
  const [projectPage, labelPage] = await Promise.all([
    api.GET("/projects/{id}", { params: { path: { id } } }),
    api.GET("/projects/{projectId}/labels", { params: { path: { projectId: id } } }),
  ]);
  const project = orPage(projectPage);
  const labels = orPage(labelPage);
  const repository = githubName(project.repositoryUrl) ?? "OWNER/REPOSITORY";

  return (
    <>
      <ProjectHeader api={api} project={project} active="settings" page="Import issues" />
      <div className="settings">
        <section className="card">
          <h2>Get your file</h2>
          <details className="creator" open>
            <summary>GitHub</summary>
            <p>Run this command with the <a href="https://cli.github.com" rel="noopener noreferrer" target="_blank">GitHub
              CLI</a>. It saves up to 5,000 issues, and no pull requests:</p>
            <pre className="command"><code>{`gh issue list --repo ${repository} --state all --limit 5000 --json number,title,body,state,stateReason,labels,createdAt,url > issues.json`}</code></pre>
          </details>
          <details className="creator">
            <summary>GitLab</summary>
            <p>On the project&apos;s issues page, use &quot;Export as CSV&quot;. A JSON file from GitLab&apos;s issues API also works.</p>
          </details>
          <details className="creator">
            <summary>Jira, Trello, Linear and others</summary>
            <p>Export the issues as CSV. You choose what each column means. The file needs a header row and a
              column with an ID that never changes. Nexus uses it to recognize issues it already imported. A Trello
              JSON export does not work.</p>
          </details>
          <details className="creator">
            <summary>Another Nexus project</summary>
            <p>Open that project&apos;s settings and choose &quot;Export issues&quot;.</p>
          </details>
        </section>
        {project.archived
          ? <p className="notice">This project is archived. Restore it before you import.</p>
          : <ImportForm projectId={id} labelCount={labels.length} />}
        <section className="card">
          <h2>What is imported</h2>
          <p>Titles, descriptions, labels, creation dates, status and, when the file has it, priority. Open issues
            from GitHub and GitLab go to the Backlog. You become the creator of every issue, and nobody is notified.</p>
          <p className="muted">Comments, attachments, authors, assignees and links between issues are not imported.
            Importing the same file again adds only new issues. It does not update the ones already imported.</p>
        </section>
      </div>
    </>
  );
}
