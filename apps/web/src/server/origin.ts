import "server-only";

/**
 * Route Handlers have none of a Server Action's Origin check, so each one that changes something
 * calls this first (ADR-073). The Origin must be this site (the Host the browser asked for), and
 * only JSON is accepted (other sites cannot send it without permission). The session cookies are
 * also SameSite=Strict. Null = the request may go on.
 */
export function refusedRequest(request: Request): { status: number; message: string } | null {
  const origin = request.headers.get("origin");
  if (!origin || !URL.canParse(origin) || new URL(origin).host !== request.headers.get("host")) {
    return { status: 403, message: "This request did not come from Nexus." };
  }
  if (request.headers.get("content-type")?.split(";")[0].trim() !== "application/json") {
    return { status: 415, message: "Send JSON." };
  }
  return null;
}
