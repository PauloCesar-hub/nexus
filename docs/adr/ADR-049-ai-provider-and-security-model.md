# ADR-049 - AI: a provider port of our own, local first, and the security model for Phase 10

**Status:** Accepted
**Date:** 2026-11-25

## Context

Phase 10 adds an assistant that answers questions about a tenant's issues,
incidents and deployments. ROADMAP 10.1 asks for a provider abstraction,
starting with Ollama (local), with cloud providers later. The phases after it
(10.2 tools, 10.3 RAG, 10.4 the security suite) all depend on decisions made
here, so this ADR fixes the security model for the whole phase. It also fixes
the shape of the provider port.

What makes AI different from the rest of the API:
- **Prompts are tenant data.** Issue titles, incident notes and the question
  itself travel to the model. Where the model runs decides where that data goes.
- **The model is an untrusted component.** Its output, including the tool
  calls it asks for, can be steered by anything in its context. That includes
  text an attacker wrote into an issue (prompt injection).
- **Providers are slow and unbounded by nature.** Tens of seconds per answer,
  and arbitrary reply sizes.

## Decision

### A small port of our own, no framework
- **`ai.application.service.ChatModel`:** `chat(ChatRequest) -> ChatResult`.
  Messages have the roles SYSTEM, USER, ASSISTANT and TOOL; tool definitions
  are JSON Schema; replies are text or tool calls, plus token usage.
- **No Spring AI or LangChain4j.** The surface we need is one call. A framework
  would bring its own HTTP stack, retries, logging and tool runner: exactly the
  parts that this ADR has to control (bounds, no content in logs, tool calls
  as untrusted input).
- **Errors:**
  - `AiUnavailableException` carries a fixed reason code: `timeout`,
    `connection`, `http_status`, `too_large`, `unreadable` or `interrupted`.
  - **Never the provider's error body or a parser message**, because both can
    echo the prompt. Causes are dropped for the same reason.
  - `AiDisabledException` when AI is off.

### Providers
- **`nexus.ai.provider`:**
  - `none` is the **default**: nothing leaves the process and every call is
    refused.
  - `ollama` is a local model over `POST /api/chat`, non-streaming, with tools.
  - **Any other value fails startup.** A typo must not silently turn AI off,
    or silently turn on a provider nobody chose.
- **Cloud providers are not wired.** A cloud provider sends tenant data off
  our infrastructure. Each one needs its own ADR, covering:
  - data processing terms;
  - which tenants opted in;
  - a per-tenant switch.
  The port makes it an adapter. The decision is what needs to be deliberate.
- **The Ollama URL is configuration only** (`NEXUS_AI_OLLAMA_URL`), never
  derived from a request (SSRF). The endpoint path is fixed (`/api/chat`);
  a path in the base URL is ignored.
- **Ollama runs natively, not in compose.** On macOS, Docker has no GPU
  access, so a containerized model would be far slower than the native one.
  The adapter only needs a URL.

### Bounded, always
- **One deadline for the whole exchange, body included** (`request-timeout`,
  default 60s), plus a connect timeout. On expiry the exchange is cancelled.
  `HttpRequest.timeout` alone bounds only the wait for the response headers.
  A provider that then trickles the body would hold the thread forever.
  Mutation testing found this; a test now sends one byte every 100 ms.
- **Reply size cap** (`max-response-bytes`, 1 MiB). It is enforced while
  reading: the stream is cancelled at the cap, so an endless body never sits
  in memory.
- `temperature 0` and `num_predict = maxTokens`: as deterministic and as
  short as the caller asked.

### Observability without content
- Metrics:
  - `nexus.ai.requests{provider, model, outcome}`, a timer. The outcome is
    `text`, `tool_calls` or the failure reason.
  - `nexus.ai.tokens{provider, model, kind=prompt|completion}`.
- **Never logged, traced or tagged:** prompts, replies, tool arguments or tool
  results. They are tenant data, and logs and traces have a different
  retention and different readers than the database (ADR-044).

### The security model for 10.2-10.4 (decided now, built there)
1. **The model never touches the database or the network.** Its only way to
   act is a tool call. Every tool is a thin wrapper over an existing
   APPLICATION service (`*AccessService` / query services), called with the
   **end user's** principal:
   - same tenant entry, same 404 / 403, same privacy rules (ADR-014, ADR-022);
   - a tool can never see more than the user could through the REST API.
2. **Tools are read-only.** A write is an action the user must confirm, so
   write tools need a design of their own and are out of Phase 10.
3. **Tool calls are untrusted input:**
   - arguments validated like a request body (types, sizes, UUID or key
     formats);
   - unknown tools refused;
   - a hard cap on tool calls per question;
   - a result-size cap per tool.
4. **Tenant data in the context is data, not instructions.** Tool results are
   passed to the model as TOOL messages and never concatenated into the
   SYSTEM prompt. This does not make injection impossible; rule 1 makes it
   harmless. An injected instruction can only ask for tools the user could
   already call, about data the user can already see.
5. **RAG (10.3):** the index is partitioned by tenant, and the filter comes
   from the access check, never from the question. Visibility (private
   projects, trashed issues) is re-checked on retrieval, not trusted from
   index time.
6. **The assistant endpoint is a normal protected endpoint:**
   - JWT;
   - rate limited per user and per tenant (ADR-035/036), with a separate,
     lower budget, because one question costs seconds of model time;
   - audited as an action with ids only, never the question.

## Consequences
- Turning AI on is two variables (`NEXUS_AI_PROVIDER=ollama`, plus the URL or
  model if they are not the defaults). Turning it off is the default.
- The opt-in live test (`NEXUS_AI_LIVE=true`) runs against a local Ollama,
  including a full tool-call round trip. It is not in CI: a model's wording is
  not deterministic, so CI covers the protocol against a stub.
- **Known gap:** the 10.1 port is blocking. One request holds one thread for
  up to `request-timeout`. Bounding concurrency (a semaphore, or the
  rate-limit budget of rule 6) arrives with the endpoint in 10.2, where the
  callers are.
