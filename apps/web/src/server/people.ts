import "server-only";
import type { Api } from "./api";

/**
 * Names for the ids an issue carries, for display only. Only the first 100 members are read: the
 * page falls back to a neutral text for anyone else, and for people who have left.
 */
export async function memberNames(api: Api, organizationId: string | undefined): Promise<Map<string, string>> {
  if (!organizationId) return new Map();
  const page = await api.GET("/organizations/{organizationId}/members", {
    params: { path: { organizationId }, query: { limit: 100 } },
  });
  return new Map((page.data?.items ?? []).map((member) => [member.userId ?? "", member.displayName ?? ""]));
}

/** For breadcrumbs: never fails the page. */
export async function organizationName(api: Api, id: string | undefined): Promise<string> {
  if (!id) return "Organization";
  const organization = await api.GET("/organizations/{id}", { params: { path: { id } } });
  return organization.data?.name ?? "Organization";
}
