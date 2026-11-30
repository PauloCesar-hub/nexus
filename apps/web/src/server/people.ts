import "server-only";
import type { components } from "@/api/schema";
import type { Api } from "./api";

export type Member = components["schemas"]["MemberResponse"];

/** For display only: at most the first 100 members, and none if they cannot be read. */
export async function firstMembers(api: Api, organizationId: string | undefined): Promise<Member[]> {
  if (!organizationId) return [];
  const page = await api.GET("/organizations/{organizationId}/members", {
    params: { path: { organizationId }, query: { limit: 100 } },
  });
  return page.data?.items ?? [];
}

/**
 * Names for the ids an issue carries, for display only. The page falls back to a neutral text for
 * anyone outside the first 100 members, and for people who have left.
 */
export async function memberNames(api: Api, organizationId: string | undefined): Promise<Map<string, string>> {
  return namesOf(await firstMembers(api, organizationId));
}

export function namesOf(members: Member[]): Map<string, string> {
  return new Map(members.map((member) => [member.userId ?? "", member.displayName ?? ""]));
}

/** For breadcrumbs: never fails the page. */
export async function organizationName(api: Api, id: string | undefined): Promise<string> {
  if (!id) return "Organization";
  const organization = await api.GET("/organizations/{id}", { params: { path: { id } } });
  return organization.data?.name ?? "Organization";
}
