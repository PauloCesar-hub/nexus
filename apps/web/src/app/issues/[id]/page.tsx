import { randomUUID } from "node:crypto";
import { labelOf, issueStamp } from "@/lib/issues";
import type { Comment } from "@/lib/comments";
import { orPage } from "@/lib/load";
import { memberNames, organizationName } from "@/server/people";
import { signedInApi } from "@/server/session";
import { Avatar, Breadcrumbs, LabelChip, StatusPill, TimeAgo } from "@/ui/parts";
import { Comments } from "./Comments";
import { IssueEditor } from "./IssueEditor";
import { IssueLive } from "./IssueLive";

export default async function IssuePage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  const api = await signedInApi();
  const issue = orPage(await api.GET("/issues/{id}", { params: { path: { id } } }));
  const [projectPage, commentPage, mePage] = await Promise.all([
    api.GET("/projects/{id}", { params: { path: { id: issue.projectId! } } }),
    api.GET("/issues/{issueId}/comments", { params: { path: { issueId: id }, query: { limit: 100 } } }),
    api.GET("/me"),
  ]);
  const project = orPage(projectPage);
  const comments = orPage(commentPage);
  const me = orPage(mePage);
  const [organization, names] = await Promise.all([
    organizationName(api, project.organizationId),
    memberNames(api, project.organizationId),
  ]);
  const nameOf = (userId: string | undefined) => (userId && names.get(userId)) || "Someone";

  return (
    <>
      <Breadcrumbs items={[
        { label: organization, href: `/projects?${new URLSearchParams({ org: project.organizationId ?? "" })}` },
        { label: project.name ?? "", href: `/projects/${issue.projectId}` },
        { label: issue.key ?? "" },
      ]} />
      <div className="page-head"><h1>{issue.title} <span className="muted">{issue.key}</span></h1></div>
      <div className="issue-meta">
        <StatusPill status={issue.status} />
        <span className="muted">
          {nameOf(issue.creatorId)} opened this <TimeAgo iso={issue.createdAt} /> - updated{" "}
          <TimeAgo iso={issue.updatedAt} /> - Version {issue.version}
        </span>
      </div>
      <IssueLive projectId={issue.projectId!} issueId={id} stamp={issueStamp(issue)}>
        <div className="issue-grid">
          {/* key: a NEW version starts a fresh editor. Only a save or the Reload button brings one in. */}
          <IssueEditor
            key={issue.version ?? 0}
            id={id}
            version={issue.version ?? 0}
            readOnly={project.archived ?? false}
            author={nameOf(issue.creatorId)}
            authorId={issue.creatorId}
            issue={{
              title: issue.title ?? "",
              description: issue.description ?? "",
              priority: issue.priority ?? "",
              status: issue.status ?? "",
            }}
          >
            <section>
              <h2>Assignee</h2>
              {issue.assigneeId ? (
                <><Avatar name={nameOf(issue.assigneeId)} seed={issue.assigneeId} /> {nameOf(issue.assigneeId)}</>
              ) : <span className="muted">No one</span>}
            </section>
            <section>
              <h2>Labels</h2>
              {(issue.labels ?? []).length === 0 && <span className="muted">None</span>}
              {(issue.labels ?? []).map((label) => <LabelChip key={label.id} name={label.name} color={label.color} />)}
            </section>
            {project.archived && (
              <section>
                <h2>Read-only</h2>
                This project is archived. Status: {labelOf(issue.status)}. Priority: {labelOf(issue.priority)}.
              </section>
            )}
          </IssueEditor>
          <Comments
            key={id}
            issueId={id}
            initialKey={randomUUID()}
            initial={(comments.items ?? []) as Comment[]}
            initialCursor={comments.nextCursor}
            me={{ id: me.userId ?? "", name: me.displayName ?? "" }}
            readOnly={project.archived ?? false}
          />
        </div>
      </IssueLive>
    </>
  );
}
