import type { Metadata } from "next";
import Link from "next/link";
import { redirect } from "next/navigation";
import { orPage } from "@/lib/load";
import { describe } from "@/lib/notifications";
import { problemCode } from "@/lib/problem";
import type { Api } from "@/server/api";
import { signedInApi } from "@/server/session";
import { EmptyState, StatusIcon, TimeAgo } from "@/ui/parts";
import { openNotification } from "./actions";
import { ReadButton } from "./ReadButton";

export const metadata: Metadata = { title: "Notifications" };

/** Small on purpose: every different issue on a page is one more API read. */
const PAGE_SIZE = 15;

/**
 * A notification has ids only (ADR-029), so each issue is read with the caller's own access. An
 * issue in the trash, or one that cannot be read, is left out: its notification has no title.
 */
async function issuesOf(api: Api, ids: string[]) {
  const answers = await Promise.all([...new Set(ids)].map((id) =>
    api.GET("/issues/{id}", { params: { path: { id } } }).catch(() => null)));
  return new Map(answers.flatMap((answer) => answer?.data ? [[answer.data.id ?? "", answer.data] as const] : []));
}

export default async function NotificationsPage({ searchParams }: {
  searchParams: Promise<{ view?: string | string[]; cursor?: string | string[] }>;
}) {
  const query = await searchParams;
  const unread = query.view === "unread";
  const cursor = typeof query.cursor === "string" ? query.cursor : undefined;
  const base = unread ? "/notifications?view=unread" : "/notifications";
  const api = await signedInApi();
  const result = await api.GET("/me/notifications", { params: { query: { unread, cursor, limit: PAGE_SIZE } } });
  if (cursor && problemCode(result.error) === "invalid_cursor") redirect(base);
  const page = orPage(result);
  const items = page.items ?? [];
  const issues = await issuesOf(api, items.flatMap((item) => item.issueId ?? []));

  return (
    <>
      <div className="page-head">
        <h1>Notifications</h1>
        <ReadButton />
      </div>
      <div className="box">
        <div className="box-head">
          <nav className="tabs" aria-label="Notifications to show">
            <Link href="/notifications" aria-current={unread ? undefined : "page"}>All</Link>
            <Link href="/notifications?view=unread" aria-current={unread ? "page" : undefined}>Unread</Link>
          </nav>
        </div>
        {items.length === 0 ? (
          <EmptyState icon="bell" title={unread ? "You are all caught up" : "No notifications yet"}>
            <p>You hear about issues assigned to you, status changes in your issues, and new issues in projects you were added to.</p>
          </EmptyState>
        ) : (
          <ul className="notification-list">
            {items.map((item) => {
              const issue = issues.get(item.issueId ?? "");
              return (
                <li key={item.id} className="row notification" data-unread={item.readAt ? undefined : "true"}>
                  <span className="unread-dot">{!item.readAt && <span className="sr-only">Unread</span>}</span>
                  <StatusIcon status={issue?.status} />
                  <div className="row-main">
                    {issue ? (
                      <form action={openNotification}>
                        <input type="hidden" name="id" value={item.id} />
                        <input type="hidden" name="issueId" value={issue.id} />
                        <button type="submit" className="link-button">{issue.title}</button>
                      </form>
                    ) : <span className="muted">This issue is not available right now.</span>}
                    <div className="row-meta">
                      {issue && <>{issue.key} - </>}{describe(item)} - <TimeAgo iso={item.createdAt} />
                    </div>
                  </div>
                  {!item.readAt && item.id && <ReadButton id={item.id} />}
                </li>
              );
            })}
          </ul>
        )}
      </div>
      <div className="pager">
        {cursor && <Link href={base}>Newest</Link>}
        {page.nextCursor && (
          <Link href={`/notifications?${new URLSearchParams({ ...(unread ? { view: "unread" } : {}), cursor: page.nextCursor })}`}>
            Older
          </Link>
        )}
      </div>
    </>
  );
}
