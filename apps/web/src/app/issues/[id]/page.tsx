import { randomUUID } from "node:crypto";
import { labelOf } from "@/lib/issues";
import { ActionButton } from "@/lib/ActionButton";
import type { Comment } from "@/lib/comments";
import { orPage } from "@/lib/load";
import { firstMembers, namesOf, organizationName } from "@/server/people";
import { signedInApi } from "@/server/session";
import { Avatar, Breadcrumbs, StatusPill, TimeAgo } from "@/ui/parts";
import { trashIssue } from "./actions";
import { Comments } from "./Comments";
import { IssueEditor } from "./IssueEditor";
import { IssueLive } from "./IssueLive";
import { LabelPicker, type Label } from "./LabelPicker";

export default async function IssuePage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  const api = await signedInApi();
  const issue = orPage(await api.GET("/issues/{id}", { params: { path: { id } } }));
  const [projectPage, commentPage, mePage, labelPage] = await Promise.all([
    api.GET("/projects/{id}", { params: { path: { id: issue.projectId! } } }),
    api.GET("/issues/{issueId}/comments", { params: { path: { issueId: id }, query: { limit: 100 } } }),
    api.GET("/me"),
    api.GET("/projects/{projectId}/labels", { params: { path: { projectId: issue.projectId! } } }),
  ]);
  const project = orPage(projectPage);
  const comments = orPage(commentPage);
  const me = orPage(mePage);
  const labels = orPage(labelPage) as Label[];
  const [organization, members] = await Promise.all([
    organizationName(api, project.organizationId),
    firstMembers(api, project.organizationId),
  ]);
  const names = namesOf(members);
  // Only decides which buttons to SHOW. The API checks the permission itself (ADR-013), and someone
  // outside the first 100 members still gets the buttons.
  const role = members.find((member) => member.userId === me.userId)?.role;
  const mayManage = role !== "MEMBER";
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
      <IssueLive projectId={issue.projectId!} issueId={id} version={issue.version ?? 0}>
        <div className="issue-grid">
          {/* key: a NEW version starts a fresh editor. Only a save or the Reload button brings one in. */}
          <IssueEditor
            key={issue.version ?? 0}
            id={id}
            version={issue.version ?? 0}
            readOnly={project.archived ?? false}
            author={nameOf(issue.creatorId)}
            authorId={issue.creatorId}
            people={[...names].map(([personId, name]) => ({ id: personId, name }))}
            issue={{
              title: issue.title ?? "",
              description: issue.description ?? "",
              priority: issue.priority ?? "",
              status: issue.status ?? "",
              assigneeId: issue.assigneeId ?? "",
            }}
          >
            <LabelPicker issueId={id} projectId={issue.projectId!} initial={(issue.labels ?? []) as Label[]}
              available={labels} readOnly={project.archived ?? false} />
            {mayManage && !project.archived && (
              <section>
                <h2>Trash</h2>
                <ActionButton danger confirm="Move this issue to the trash? Changes you have not saved are lost."
                  action={trashIssue.bind(null, id, issue.projectId!, issue.version ?? 0)}>Move to the trash</ActionButton>
              </section>
            )}
            {project.archived && (
              <section>
                <h2>Read-only</h2>
                This project is archived. Status: {labelOf(issue.status)}. Priority: {labelOf(issue.priority)}.
                Assignee:{" "}
                {issue.assigneeId
                  ? <><Avatar name={nameOf(issue.assigneeId)} seed={issue.assigneeId} /> {nameOf(issue.assigneeId)}</>
                  : "no one"}.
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
            mayManage={mayManage}
          />
        </div>
      </IssueLive>
    </>
  );
}
