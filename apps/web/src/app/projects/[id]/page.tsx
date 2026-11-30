import Link from "next/link";
import { redirect } from "next/navigation";
import { filterQuery, labelOf, parseFilters, PRIORITIES, SORTS, STATUSES, statusesFor, type IssueView } from "@/lib/issues";
import { orPage } from "@/lib/load";
import { problemCode } from "@/lib/problem";
import { memberNames, organizationName } from "@/server/people";
import { signedInApi } from "@/server/session";
import { Icon } from "@/ui/icons";
import { Avatar, Breadcrumbs, EmptyState, LabelChip, Priority, StatusIcon, TimeAgo } from "@/ui/parts";
import { LiveRefresh } from "./LiveRefresh";

const VIEWS: { view: IssueView; label: string }[] = [
  { view: "open", label: "Open" }, { view: "closed", label: "Closed" }, { view: "all", label: "All" },
];

export default async function ProjectPage({ params, searchParams }: {
  params: Promise<{ id: string }>;
  searchParams: Promise<Record<string, string | string[] | undefined>>;
}) {
  const { id } = await params;
  const query = await searchParams;
  const filters = parseFilters(query);
  const cursor = typeof query.cursor === "string" ? query.cursor : undefined;
  const api = await signedInApi();
  const project = orPage(await api.GET("/projects/{id}", { params: { path: { id } } }));
  const [issuePage, organization, names] = await Promise.all([
    api.GET("/projects/{projectId}/issues", {
      params: {
        path: { projectId: id },
        query: {
          status: statusesFor(filters), priority: filters.priority ? [filters.priority] : undefined,
          sort: filters.sort, q: filters.q, cursor, limit: 50,
        },
      },
    }),
    organizationName(api, project.organizationId),
    memberNames(api, project.organizationId),
  ]);
  // A cursor belongs to one set of filters (ADR-012): after a change, start again.
  if (cursor && problemCode(issuePage.error) === "invalid_cursor") redirect(`/projects/${id}${filterQuery(filters)}`);
  const issues = orPage(issuePage);
  const items = issues.items ?? [];
  const filtered = Boolean(filters.q || filters.status || filters.priority || filters.view !== "open" || cursor);

  return (
    <>
      <Breadcrumbs items={[
        { label: organization, href: `/projects?${new URLSearchParams({ org: project.organizationId ?? "" })}` },
        { label: project.name ?? "" },
      ]} />
      <div className="page-head">
        <h1>{project.key} - {project.name}</h1>
        <span className="badge">
          {project.visibility === "PRIVATE" ? <><Icon name="lock" />Private</> : "Organization"}
        </span>
        <Link className="button secondary" href={`/projects/${id}/labels`}><Icon name="tag" />Labels</Link>
        {project.archived ? <span className="badge">Archived: read-only</span> : (
          <Link className="button" href={`/projects/${id}/issues/new`}><Icon name="plus" />New issue</Link>
        )}
      </div>
      {project.description && <p className="muted">{project.description}</p>}

      {/* key: after following a link, the fields show that link's filters */}
      <form className="filters" role="search" key={filterQuery(filters)}>
        <input type="hidden" name="view" value={filters.view} />
        <input name="q" type="search" defaultValue={filters.q} placeholder="Find by title or description" maxLength={200}
          aria-label="Find by title or description" />
        <select name="status" defaultValue={filters.status ?? ""} aria-label="Status">
          <option value="">Any status</option>
          {STATUSES.map((status) => <option key={status} value={status}>{labelOf(status)}</option>)}
        </select>
        <select name="priority" defaultValue={filters.priority ?? ""} aria-label="Priority">
          <option value="">Any priority</option>
          {PRIORITIES.map((priority) => <option key={priority} value={priority}>{labelOf(priority)}</option>)}
        </select>
        <select name="sort" defaultValue={filters.sort} aria-label="Sort by">
          {SORTS.map((sort) => <option key={sort.value} value={sort.value}>{sort.label}</option>)}
        </select>
        <button type="submit" className="secondary"><Icon name="search" />Search</button>
      </form>

      <div className="box issue-list">
        <div className="box-head">
          <nav className="tabs" aria-label="Issues to show">
            {VIEWS.map(({ view, label }) => (
              <Link key={view} href={`/projects/${id}${filterQuery({ ...filters, view, status: undefined })}`}
                aria-current={!filters.status && filters.view === view ? "page" : undefined}>{label}</Link>
            ))}
          </nav>
          <span style={{ marginLeft: "auto" }}><LiveRefresh projectId={id} /></span>
        </div>
        {items.length === 0 ? (
          <EmptyState icon="issue" title={filtered ? "No issues match" : "No open issues"}>
            {filtered
              ? <p><Link href={`/projects/${id}`}>Clear the filters</Link></p>
              : <p>Issues track tasks, bugs and ideas.</p>}
          </EmptyState>
        ) : (
          <ul>
            {items.map((issue) => {
              const assignee = issue.assigneeId ? names.get(issue.assigneeId) || "Someone" : null;
              return (
                <li key={issue.id} className="row">
                  <StatusIcon status={issue.status} />
                  <div className="row-main">
                    <Link className="row-title" href={`/issues/${issue.id}`}>{issue.title}</Link>
                    {(issue.labels ?? []).map((label) => <LabelChip key={label.id} name={label.name} color={label.color} />)}
                    <div className="row-meta">
                      {issue.key} opened <TimeAgo iso={issue.createdAt} />
                      {issue.creatorId && names.get(issue.creatorId) ? ` by ${names.get(issue.creatorId)}` : ""}
                      {" - "}{labelOf(issue.status)}
                    </div>
                  </div>
                  <div className="row-end">
                    <Priority value={issue.priority} />
                    {assignee && (
                      <>
                        <Avatar name={assignee} seed={issue.assigneeId} />
                        <span className="sr-only">Assigned to {assignee}</span>
                      </>
                    )}
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </div>
      <div className="pager">
        {cursor && <Link href={`/projects/${id}${filterQuery(filters)}`}>First page</Link>}
        {issues.nextCursor && <Link href={`/projects/${id}${filterQuery(filters, issues.nextCursor)}`}>Next page</Link>}
      </div>
    </>
  );
}
