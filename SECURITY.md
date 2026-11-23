# Security Policy

Nexus is a learning/portfolio project, not a production service handling
real user data. Even so, it is built and reviewed as if it were.

## Reporting a vulnerability

If you find a security issue (auth bypass, tenant isolation break, injection,
secrets leakage, etc.), please open a private report rather than a public
issue. If this repository has GitHub's private vulnerability reporting
enabled, use that; otherwise, open an issue titled `[SECURITY]` with minimal
public detail and request a private channel.

## Scope of security work tracked in this repo

- Authentication & session handling (`docs/security/`)
- Multi-tenancy isolation (cross-tenant access tests)
- AI tool-calling authorization boundaries (prompt injection, data
  exfiltration, tool abuse, privilege escalation — see Section 24 of the
  project brief)
- Dependency vulnerabilities (tracked via the CI security-scan stage)

## Non-goals

This project does not process real personal data, payment data, or
production secrets. Any credentials committed to this repo are for local
development only and must never be reused elsewhere.
