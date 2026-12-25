# ADR 002: Strict RFC 7807 Problem Details Error Model

## Status
Accepted

## Context
Inconsistent JSON error bodies force brittle client parsing and risk leaking internal stack traces.

## Decision
Return `application/problem+json` with required fields (`type`, `title`, `status`, `detail`, `instance`) across every 4xx/5xx path and validate responses against `problem-details.schema.json`.

## Consequences
- **Pros:** Uniform error handling across auth, validation, idempotency conflicts, and upstream faults; zero stack-trace leakage.
- **Cons:** Slightly more verbose error payloads for simple client checks.
