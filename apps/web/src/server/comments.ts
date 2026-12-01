import "server-only";
import type { Comment, CommentPage } from "@/lib/comments";
import type { Api } from "./api";

/** One page of an issue's comments, oldest first, with the API's status (for when there is no page). */
export async function commentPage(api: Api, issueId: string, cursor?: string): Promise<{ status: number; page: CommentPage | null }> {
  const { data, response } = await api.GET("/issues/{issueId}/comments", {
    params: { path: { issueId }, query: { limit: 100, cursor } },
  });
  return { status: response.status, page: data ? { items: (data.items ?? []) as Comment[], nextCursor: data.nextCursor } : null };
}
