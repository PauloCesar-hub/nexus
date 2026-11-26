import Link from "next/link";
import { orPage } from "@/lib/load";
import { signedInApi } from "@/server/session";
import { IssueEditor } from "./IssueEditor";
import { LiveIssueNotice } from "./LiveIssueNotice";

export default async function IssuePage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  const api = await signedInApi();
  const issue = orPage(await api.GET("/issues/{id}", { params: { path: { id } } }));
  return (
    <>
      <p>
        <Link href={`/projects/${issue.projectId}`}>Back to the project</Link>
      </p>
      <h1>
        {issue.key} - {issue.title}
      </h1>
      <p className="muted">
        Version {issue.version} - updated {issue.updatedAt}
      </p>
      <LiveIssueNotice projectId={issue.projectId!} issueId={id} />
      <IssueEditor
        id={id}
        version={issue.version ?? 0}
        issue={{
          title: issue.title ?? "",
          description: issue.description ?? "",
          priority: issue.priority ?? "",
          status: issue.status ?? "",
        }}
      />
    </>
  );
}
