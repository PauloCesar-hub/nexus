import type { Metadata } from "next";
import Link from "next/link";
import { redirect } from "next/navigation";
import { eventName, metadataText } from "@/lib/audit";
import { orPage } from "@/lib/load";
import { problemCode } from "@/lib/problem";
import { firstMembers, namesOf } from "@/server/people";
import { signedInApi } from "@/server/session";
import { isUuid } from "@/server/sse";
import { Icon } from "@/ui/icons";
import { OrganizationHeader } from "@/ui/OrganizationHeader";
import { EmptyState, TimeAgo } from "@/ui/parts";

export const metadata: Metadata = { title: "Audit log" };

type Filter = { type?: string; actor?: string };

export default async function AuditPage({ params, searchParams }: {
  params: Promise<{ id: string }>; searchParams: Promise<Record<string, string | string[] | undefined>>;
}) {
  const { id } = await params;
  const query = await searchParams;
  const one = (name: string) => (typeof query[name] === "string" && query[name] ? (query[name] as string) : undefined);
  const cursor = one("cursor");
  const filter: Filter = { type: one("type")?.slice(0, 100), actor: isUuid(query.actor) ? query.actor : undefined };
  const base = `/organizations/${id}/audit`;
  const link = (wanted: Filter, page?: string) => `${base}?${new URLSearchParams({
    ...(wanted.type ? { type: wanted.type } : {}),
    ...(wanted.actor ? { actor: wanted.actor } : {}),
    ...(page ? { cursor: page } : {}),
  })}`;
  const api = await signedInApi();
  const [result, people] = await Promise.all([
    api.GET("/organizations/{organizationId}/audit-events", {
      params: { path: { organizationId: id }, query: { type: filter.type, actorId: filter.actor, limit: 50, cursor } },
    }),
    firstMembers(api, id),
  ]);
  if (cursor && problemCode(result.error) === "invalid_cursor") redirect(link(filter));
  const refused = problemCode(result.error) === "forbidden";
  const events = refused ? { items: [], nextCursor: undefined } : orPage(result);
  const names = namesOf(people);
  const items = events.items ?? [];

  return (
    <>
      <OrganizationHeader api={api} id={id} active="audit" />
      <div className="page-head"><h1>Audit log</h1></div>
      {refused ? (
        <EmptyState icon="lock" title="Only owners and admins can see the audit log" />
      ) : (
        <>
          <p className="muted">Who did what, newest first. Choose an action or a person to filter. Entries cannot be changed.</p>
          {(filter.type || filter.actor) && (
            <p>
              {filter.type && <span className="badge">{eventName(filter.type)}</span>}{" "}
              {filter.actor && <span className="badge">{names.get(filter.actor) || "Someone"}</span>}{" "}
              <Link href={base}>Clear the filters</Link>
            </p>
          )}
          <div className="box">
            {items.length === 0 ? <EmptyState icon="log" title="No entries" /> : (
              <ul className="audit-list">
                {items.map((event) => (
                  <li key={event.id} className="row">
                    <span className="muted"><Icon name="log" /></span>
                    <div className="row-main">
                      <Link className="row-link" href={link({ ...filter, type: event.type })}>{eventName(event.type)}</Link>
                      {" by "}
                      {event.actorId
                        ? <Link href={link({ ...filter, actor: event.actorId })}>{names.get(event.actorId) || "Someone"}</Link>
                        : "Nexus"}
                      <div className="row-meta">
                        <TimeAgo iso={event.occurredAt} />{event.resourceId && ` - ${event.resourceId}`}
                      </div>
                      {metadataText(event.metadata) && <div className="row-meta">{metadataText(event.metadata)}</div>}
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </div>
          <div className="pager">
            {cursor && <Link href={link(filter)}>Newest</Link>}
            {events.nextCursor && <Link href={link(filter, events.nextCursor)}>Older</Link>}
          </div>
        </>
      )}
    </>
  );
}
