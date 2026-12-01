import { cookies } from "next/headers";
import { readCapped } from "@/lib/capped";
import { messageFor, problemCode } from "@/lib/problem";
import { nexusApi } from "@/server/api";
import { config } from "@/server/config";
import { refusedRequest } from "@/server/origin";
import { ACCESS_COOKIE, requestClientIp } from "@/server/session";
import { isUuid } from "@/server/sse";

const MAX_BODY = 16_000;   // bytes: 2,000 characters, even if each one needs several

const failed = (status: number, message: string) =>
  Response.json({ error: message }, { status, headers: { "Cache-Control": "no-store" } });

/**
 * POST /projects/{id}/assistant/ask {question} - one question to the assistant (ADR-050).
 *
 * A route and not a Server Action: those run one at a time, and a model can take minutes, so
 * signing out or saving would wait behind it. `refusedRequest` replaces their Origin check.
 */
export async function POST(request: Request, { params }: { params: Promise<{ id: string }> }): Promise<Response> {
  const { id } = await params;
  const refused = refusedRequest(request);
  if (refused) return failed(refused.status, refused.message);
  if (!isUuid(id)) return failed(404, messageFor("project_not_found"));
  const token = (await cookies()).get(ACCESS_COOKIE)?.value;
  if (!token) return failed(401, messageFor("unauthenticated"));

  const text = await readCapped(request, MAX_BODY);
  if (text === null) return failed(413, "The question is too long.");
  let question: unknown;
  try {
    question = JSON.parse(text)?.question;
  } catch {
    question = null;
  }
  if (typeof question !== "string" || !question.trim()) return failed(400, "Write a question first.");

  const result = await nexusApi(token, await requestClientIp(), config.assistantTimeoutMs)
    .POST("/projects/{projectId}/assistant/questions", { params: { path: { projectId: id } }, body: { question } })
    .catch(() => null);
  if (!result) return failed(504, "The assistant took too long, or could not be reached. Try again.");
  if (!result.data) return failed(result.response.status, messageFor(problemCode(result.error)));
  const { answer, outcome, toolCalls } = result.data;
  return Response.json(
    { answer: answer ?? "", outcome: outcome ?? "", tools: (toolCalls ?? []).map((call) => call.tool ?? "") },
    { headers: { "Cache-Control": "no-store" } },
  );
}
