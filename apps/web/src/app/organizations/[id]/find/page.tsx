import type { Metadata } from "next";
import Link from "next/link";
import { redirect } from "next/navigation";
import { orPage } from "@/lib/load";
import { signedInApi } from "@/server/session";
import { EmptyState } from "@/ui/parts";

export const metadata: Metadata = { title: "Find an issue" };

/** /organizations/{id}/find?key=WEB-12 opens the issue. One the caller cannot see is "not found". */
export default async function FindIssuePage({ params, searchParams }: {
  params: Promise<{ id: string }>; searchParams: Promise<{ key?: string | string[] }>;
}) {
  const { id } = await params;
  const query = await searchParams;
  const key = typeof query.key === "string" ? query.key.trim().toUpperCase() : "";
  const back = `/dashboard?${new URLSearchParams({ org: id })}`;
  const api = await signedInApi();
  if (/^[A-Z][A-Z0-9]{1,9}-[1-9][0-9]{0,8}$/.test(key)) {
    const result = await api.GET("/organizations/{organizationId}/issues/{key}", {
      params: { path: { organizationId: id, key } },
    });
    if (result.data || result.response.status !== 404) redirect(`/issues/${orPage(result).id}`);
  }
  return (
    <EmptyState icon="search" title="Issue not found">
      <p>No issue that you can see has this key. Keys look like WEB-12.</p>
      <Link className="button" href={back}>Back to the dashboard</Link>
    </EmptyState>
  );
}
