# ADR-050 - The assistant: read-only tools over application services, with the end user's access

**Status:** Accepted (get_metrics values: amended by ADR-052)
**Date:** 2026-11-25

## Context

ROADMAP 10.2 asks for tool calling ONLY:
- the tools are `get_project`, `get_issue`, `search_issues`, `get_incidents`,
  `get_deployments`, `get_metrics` and `get_audit_events`;
- the LLM never touches the database;
- every tool call goes through the same tenant checks as the REST API, with the
  **end user's** identity.

ADR-049 fixed the security model. This ADR is how it is built.

The threat to design for is **prompt injection**. Anyone who can write an issue
description can put instructions in front of the model. So the model has to be
treated as an attacker that holds the user's session. It may do anything the
user could do with read-only tools, and nothing else.

## Decision

### Endpoint: `POST /projects/{projectId}/assistant/questions`
- **Body:** `{"question": "..."}`, between 1 and 2,000 characters.
- **Response:** `{answer, model, outcome, toolCalls: [{tool, outcome}]}`.
  - `answer` is plain text written by a model; clients escape it (ADR-016).
  - `toolCalls` lets a person see what was looked up.
- **Scoped to ONE project.** The scope is fixed by the server, from the path and
  the principal, before the model runs (`AssistantScope`):
  - the project's organization;
  - the project;
  - its key;
  - the caller.
- **No tool takes a scope argument:** no organization, project or user id. A
  unit test fails if a tool argument ends in `id` or names a scope.
- **Order of checks:**
  1. project visibility: 404 `project_not_found`, byte-identical to a
     nonexistent project, and the model never runs;
  2. AI enabled: 503 `ai_disabled`;
  3. the assistant's own per-user token bucket: 429. The default is 10
     questions, refilled at 1 every 10 s, separate from the API budget because
     one question costs seconds of model time;
  4. a per-instance concurrency cap (`max-concurrent`, default 4): 503
     `ai_busy` with `Retry-After`.
- **Provider failure:** 503 `ai_unavailable`, with a fixed message. The reason
  code goes to metrics and to the audit record, never into the response.

### The loop runs WITHOUT a transaction
- A model call takes seconds. Inside a transaction it would hold a pool
  connection the whole time (ADR-023), and a tool's refusal would mark the
  shared transaction rollback-only.
- **Each tool runs its own short read-only transaction.**
- **`AssistantService` throws if a transaction is active.**
- **`IdempotencyKeyFilter` skips `LongRunningEndpoints`.** It would otherwise
  wrap the whole request in one transaction (ADR-028). The only write is the
  audit record, so there is nothing to make idempotent: asking twice is two
  questions.
- **The audit event is published after the loop** by `AssistantRecorder`, in
  its own short transaction. That is not a nested `REQUIRES_NEW`: no outer
  transaction exists.

### Tools: read models in each context, boolean access
- **Rule R6:** the `ai` context may not see other contexts' domain types. So
  each context exposes an application-level read model, with ids, text and enum
  names as strings:

  | Context | Read model |
  |---|---|
  | project | `ProjectSummaryQuery` |
  | issue | `IssueSummaryQuery` |
  | incident | `IncidentDigest` (incidents and monitored metrics) |
  | deployment | `DeploymentDigest` |
  | audit | `ListAuditEventsQuery.recentFor` |

- **Each one checks the CALLER's access itself,** with the same rules as the
  REST API: project visibility, private projects, trash excluded, and
  `audit.read` for the audit trail. This is defence in depth: the endpoint
  already checked the project, and each tool checks again in its own
  transaction, so a removal that lands mid-loop is honoured.
- **Access is checked with booleans** (`canSee`, `visibleRef`,
  `hasPermission`), and a refusal is `empty()`:
  - the assistant never catches an exception thrown by another context's
    transactional bean (CLAUDE.md);
  - "not visible" and "does not exist" are the same answer;
  - **`get_issue` with another project's key is `not_found` without querying
    at all.** The key prefix must be the scope's key, so the model cannot even
    learn whether `OTHER-1` exists.
- **`get_metrics` returns what the project monitors:** its alert rules (metric,
  comparator, threshold, severity) and the open incident of each. It does not
  return metric values, because samples are evaluated and discarded (ADR-040).
  Storing time series is a decision of its own.
- **`search_issues` filters by status and priority, newest first.** Free-text
  search over tenant data is 10.3 (RAG).

### Tool calls are untrusted input
- **The tool set is a closed enum** (`AssistantTool`), looked up by exact wire
  name. `GET_ISSUE` and ` get_issue` are unknown tools.
- **Arguments are validated like a request body** (`ToolArguments`):
  - unknown names are refused;
  - wrong types, out-of-range numbers, oversized strings and enum values outside
    the allowed set are refused;
  - error messages never echo the model's input.
- **Refusals go back TO THE MODEL as tool errors,** never as HTTP statuses:
  `invalid_arguments`, `unknown_tool`, `not_found`, `forbidden`,
  `result_too_large`, `budget_exhausted`. The user still gets an answer, and the
  response lists each tool with its outcome.
- **Bounds:**
  - at most `max-rounds` (4) model calls with tools, then **one call without
    tools**, which forces an answer;
  - at most `max-tool-calls` (8) per question;
  - each result at most 16,000 characters;
  - issue descriptions cut at 1,000 characters;
  - lists capped at 20 items (10 deployments per environment, 10 environments).
- **Tenant text travels only in TOOL messages.** The system prompt is a
  constant plus the project key (validated `[A-Z][A-Z0-9]{1,9}`, not user
  prose). It tells the model that tool results are data, not instructions.
  - That is a mitigation, not a guarantee.
  - The guarantee is the access model: an injected instruction can only make
    the model call read-only tools about data the user can already see.
  - The integration test plays this with a scripted model that obeys an
    injection asking for the audit trail. A MEMBER gets `forbidden`.

### Audit and metrics
- **Audit:** `AssistantQuestionAnswered`, in `ai.application.event`, is mapped
  to `ASSISTANT_QUESTION_ANSWERED`:
  - the resource is the project;
  - metadata is `{projectId, toolCalls, outcome}`;
  - **never the question or the answer**;
  - recorded for answers and for provider failures (outcome = the reason);
  - not recorded for refusals before the loop (404, 429, 503), because no data
    was read.
- **Metrics:** `nexus.ai.tool.calls{tool, outcome}`. Tool names come only from
  the closed set; anything else is tagged `unknown`, so model text never becomes
  a tag. Business events count questions for free (ADR-048).

## Consequences
- **Verified with a real model.** `qwen2.5:0.5b` on a local Ollama
  (`AssistantLiveIntegrationTest`, opt-in) called `get_issue`, answered
  correctly, and ignored an injected instruction in the issue description. The
  design does not depend on the model ignoring injections.
- **One question costs:** up to 5 model calls, up to 8 short read-only
  transactions, and one audit write.
- **The concurrency cap is per instance:** N replicas allow N × 4 concurrent
  questions. The per-user budget is shared through Redis when
  `nexus.rate-limit.store=redis`.
- **Out of scope:**
  - write tools (a write needs user confirmation and a design of its own);
  - conversation history (each question stands alone);
  - streaming answers;
  - organization-wide questions.
