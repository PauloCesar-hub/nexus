import "server-only";
import { Client } from "@stomp/stompjs";
import WebSocket from "ws";
import { config } from "./config";
import { closeDelayMs, sanitizeActivity, sseEvent } from "./sse";
import { jwtExpiry } from "./tokens";

const HEARTBEAT_MS = 25_000;
const CONNECT_TIMEOUT_MS = 10_000;

function wsUrl(): string {
  const url = new URL("/ws", config.apiOrigin);
  url.protocol = url.protocol === "https:" ? "wss:" : "ws:";
  return url.toString();
}

/**
 * The realtime bridge (ROADMAP 11.3, ADR-058): ONE upstream STOMP session per browser stream,
 * opened by this server with the caller's access token in CONNECT (ADR-031) - the token never
 * reaches the browser. The API checks the subscription and re-checks access on every message;
 * this side only forwards what passes `sanitizeActivity` (ids only) as Server-Sent Events.
 *
 * The stream ends - and the browser's EventSource reconnects through proxy.ts, which renews the
 * session - when: the browser goes away, the upstream closes, or the access token is about to
 * expire (after `exp` the API delivers nothing more). A refused subscription ends it with an
 * `end` event, which tells the client NOT to reconnect.
 */
export function projectActivityStream(projectId: string, accessToken: string, release: () => void,
                                      abort: AbortSignal): ReadableStream<Uint8Array> {
  const encoder = new TextEncoder();
  let client: Client | null = null;
  const timers: ReturnType<typeof setTimeout>[] = [];
  let closed = false;

  return new ReadableStream<Uint8Array>({
    start(controller) {
      const send = (chunk: string) => {
        if (!closed) controller.enqueue(encoder.encode(chunk));
      };
      const finish = () => {
        if (closed) return;
        closed = true;
        timers.forEach(clearTimeout);
        client?.deactivate().catch(() => undefined);
        release();
        try {
          controller.close();
        } catch {
          // already closed by the consumer
        }
      };

      abort.addEventListener("abort", finish, { once: true });
      send("retry: 2000\n\n");   // EventSource reconnect delay

      const expiresIn = closeDelayMs(jwtExpiry(accessToken), Date.now());
      if (expiresIn !== null) timers.push(setTimeout(finish, expiresIn));
      const heartbeat = setInterval(() => send(": ping\n\n"), HEARTBEAT_MS);
      timers.push(heartbeat as unknown as ReturnType<typeof setTimeout>);
      timers.push(setTimeout(() => {
        if (!client?.connected) finish();
      }, CONNECT_TIMEOUT_MS));

      client = new Client({
        webSocketFactory: () => new WebSocket(wsUrl(), { maxPayload: 64 * 1024 }),
        connectHeaders: { Authorization: `Bearer ${accessToken}` },
        reconnectDelay: 0,                 // the BROWSER reconnects, through a renewed session
        heartbeatIncoming: 0,
        heartbeatOutgoing: 0,
        debug: () => undefined,            // never log frames: they could carry the token
        onConnect: () => {
          client!.subscribe(`/topic/projects/${projectId}`, (message) => {
            const activity = sanitizeActivity(message.body, projectId);
            if (activity) send(sseEvent("activity", activity, activity.eventId));
          });
        },
        onStompError: () => {
          // Refused CONNECT or SUBSCRIBE (no access, ADR-031). No detail: the API's message stays here.
          send(sseEvent("end", { reason: "refused" }));
          finish();
        },
        onWebSocketClose: () => finish(),
        onWebSocketError: () => finish(),
      });
      client.activate();
    },
    cancel() {
      closed = true;
      timers.forEach(clearTimeout);
      client?.deactivate().catch(() => undefined);
      release();
    },
  });
}
