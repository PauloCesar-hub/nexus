# ADR-055 - The AI security suite: a hostile scripted model, a catalogue that cannot rot

**Status:** Accepted
**Date:** 2026-11-26

## Context

ROADMAP 10.4 asks for an AI security test suite, documented in
`docs/security/`. It must cover:
- prompt injection;
- data exfiltration;
- tool abuse;
- privilege escalation;
- cross-tenant access.

By 10.3, AI security tests already existed, spread across the assistant,
retrieval, adapter and configuration tests. Two risks came with that:
- **Gaps nobody sees.** Each feature tested its own attacks. Nobody could say
  which threats had no test.
- **A document that lies.** A list of tests in markdown goes stale the first
  time a test is renamed, and stale coverage looks like real coverage.

## Decision
- **The model is an attacker in tests.** Integration tests script it to:
  - obey injected instructions;
  - forge arguments;
  - invent tools;
  - loop.

  What is asserted is the SERVER's behaviour. Live models are only checked for
  protocol compatibility, in opt-in tests, because their wording is not
  deterministic.
- **One catalogue,** `docs/security/ai-security-tests.md`, lists threats T1-T5.
  Each row gives a control and the test(s) that prove it, wherever they live.
- **`architecture.AiSecurityCatalogTest`** fails when:
  - a cited test does not exist as a `@Test` method;
  - an attack in `ai.AiSecurityIntegrationTest` is not catalogued.

  It loads classes without initializing them, so it never starts the
  integration tests' containers in the unit job.
- **`ai.AiSecurityIntegrationTest`** holds the attacks that had no test:
  - injection through retrieved content;
  - forged roles and tool calls in tenant text;
  - tenant content in logs, metric tags and audit metadata;
  - access revoked mid-question;
  - a hostile session that must change no business row.
- **A requirement for Phase 11:** clients render assistant answers as PLAIN
  TEXT and never fetch resources named in them. Markdown images are an
  exfiltration channel (ADR-016 already forbids rendering user text as HTML).

## Consequences
- **Adding an AI feature has three steps:**
  1. add its threats to the catalogue;
  2. add new attacks to the suite;
  3. the catalogue test forces both to stay in sync.
- **Mutation testing checked the suite: 5 of 5 killed.** The write mutant first
  survived the read-only test, because the hostile session only sent invalid
  keys. That gap was fixed and the fix is recorded in the catalogue.
- **There are two independent layers against a write from a read tool:**
  - read-only transactions in every read model, which PostgreSQL enforces;
  - a fingerprint of every business table, which checks itself.
- **Residual risks are written down:** an injected model can still give a wrong
  answer about data the user can see; and the markdown exfiltration path, which
  the clients close.
