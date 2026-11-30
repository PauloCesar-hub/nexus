# Post-mortems

**Nexus has had no production incident: it has never run in production.** Every post-mortem here
comes from the chaos lab, where we caused the failure on purpose (ADR-065). The numbers are real
measurements from that lab, on one laptop. The users were simulated.

| Exercise | What failed | Status |
|---|---|---|
| [Redis stopped answering](2026-11-27-redis-hung.md) | The API stopped responding, and event delivery fell behind | Fixed |
| [The database disk filled up](2026-11-27-database-disk-full.md) | Wrong status codes, and lost retries | Fixed. Two actions open |
| [The worker died and nobody noticed](2026-11-27-worker-dead.md) | No alert | Fixed. One action open |

The other findings are in the [chaos report](../chaos/2026-11-27-chaos.md): a lost api pod (F3)
and too many log lines during a broker outage (F6).

## Writing one

Write one for every SEV1 or SEV2 incident, and for any surprise worth sharing. Copy the sections
of an existing file. **Blameless:** describe how the system allowed the failure, never who made a
mistake.

1. **Mark an exercise as an exercise**, in the title and the first line.
2. **Give the source of every number.** Write "not measured" instead of estimating.
3. **Include what went well,** so that a later change does not remove it.
4. **Every action has a status:** done, with its proof, or open, with its tracking entry.
5. **Correct the runbook** in the same PR ([runbooks](../operations/runbooks.md)).
6. **No tenant data:** no names, e-mails, issue text or event payloads.
