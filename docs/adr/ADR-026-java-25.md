# ADR-026 - Java 25 (LTS)

**Status:** Accepted
**Date:** 2026-11-24

## Context

The API was built on Java 21 (ADR-011). Java 25 is the current LTS release.
The owner moved the project to it during the Phase 3 hardening work.

## Decision

Build and run on **Java 25**, everywhere at once:
- `pom.xml`: `java.version` and `maven.compiler.release` are 25.
- `Dockerfile`: `eclipse-temurin:25-jdk-alpine` (build) and `25-jre-alpine` (runtime).
- CI: every job uses `java-version: "25"`.
- Developers need a JDK 25. Maven with an older JDK fails at once with
  `release version 25 not supported`.

## Verification

The integrated tree (the owner's hardening work merged with Phases 4 and 5.1)
was built with Temurin 25.0.5.1:
- `./mvnw clean checkstyle:check verify`: 543 tests, 0 failures, 0 Checkstyle
  violations;
- CI runs the same build on 25.
