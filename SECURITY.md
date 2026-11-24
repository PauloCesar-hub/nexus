# Security Policy

NEXUS is a private and proprietary project. Access to this repository is
restricted to people authorized by its owner. Repository access does not
authorize testing, probing, or accessing systems, accounts, infrastructure, or
data that you do not own or have explicit permission to assess.

## Reporting a vulnerability

Report suspected vulnerabilities privately. Do not disclose them in public
issues, discussions, pull requests, or other public channels.

Use GitHub's private vulnerability reporting feature for this repository when
available. If it is unavailable, contact the repository owner privately
through GitHub and request a secure way to share the report. Do not create a
public issue as a fallback.

Include, when possible:

- The affected component, version, branch, or commit.
- A concise description of the security impact and conditions required.
- Reproduction steps or a minimal proof of concept that does not access or
  expose other people's data.
- Any suggested mitigation.

Do not include real credentials, personal information, or other sensitive
data in the report. Do not access, modify, retain, or disclose data belonging
to other people. Please allow the owner a reasonable opportunity to investigate
and address the report before sharing details publicly. No response time or
particular outcome is guaranteed.

## Scope

Reports are welcome for vulnerabilities in this repository's code and
documented configuration, including authentication, authorization, tenant
isolation, input handling, secrets management, and dependency risks. The
project is under active development and is not represented as a
production-ready service. Do not test any deployed service or third-party
system without its owner's explicit authorization.

## Security practices and data

- Never commit real credentials, production secrets, or personal data.
- Local development credentials must be disposable and must not be reused
  elsewhere. Treat any exposed credential as compromised and rotate it.
- Test only with data and systems you own or are expressly authorized to use.
- The presence of security controls and tests does not guarantee that the
  software is free of vulnerabilities.