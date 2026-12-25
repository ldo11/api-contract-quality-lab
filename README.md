<p align="center">
  <img src="assets/social-preview.svg" alt="api-contract-quality-lab banner" width="100%">
</p>

# api-contract-quality-lab

[![CI](https://github.com/ldo11/api-contract-quality-lab/actions/workflows/ci.yml/badge.svg)](https://github.com/ldo11/api-contract-quality-lab/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Java 17](https://img.shields.io/badge/Java-17%20LTS-007396.svg)](pom.xml)
[![REST Assured](https://img.shields.io/badge/REST%20Assured-5.5-009688.svg)](pom.xml)
[![WireMock](https://img.shields.io/badge/WireMock-3.13-1e293b.svg)](pom.xml)

A deterministic **Java 17 + Maven + JUnit 5 + REST Assured + WireMock + JMeter** API quality lab featuring an embedded **Payment Ledger API** (zero external DB, zero secrets). It validates **JSON Schema / OpenAPI contracts**, **RFC 7807 error models**, **negative/auth/BOLA security**, **idempotency keys**, **cursor pagination invariants**, **upstream fault injection**, and a **JMeter CI smoke gate**.

---

## Problem

API test suites in regulated finance domains often miss critical failure modes when they rely on happy-path tests or flaky shared sandboxes:
- Contract drift and inconsistent error models that leak internal stack traces.
- Missing tenant isolation (BOLA/IDOR) and scope enforcement checks.
- Duplicate financial side effects when clients retry `POST` requests.
- Untested upstream faults (`503`, `429`, malformed JSON, timeouts).

---

## Architecture & Design

```mermaid
flowchart LR
  TESTS["JUnit 5 + REST Assured (Schema · Auth · Idempotency · Pagination)"] --> SUT["Embedded LedgerApiServer (Java 17 · RFC 7807)"]
  JMETER["JMeter 5.6.3 Smoke Plan (perf/smoke.jmx)"] --> SUT
  SUT -->|"GET /risk/score"| WM["WireMock Stub (200 · 429 · 503 · non-JSON 502 · timeout)"]
  SUT --> MEM[("In-Memory Ledger & Idempotency Store")]
```

### Architectural Decision Records (ADRs)
- [ADR 001: Embedded JDK HttpServer + WireMock Over External DB](docs/adr/001-embedded-sut-and-wiremock.md)
- [ADR 002: Strict RFC 7807 Problem Details Error Model](docs/adr/002-rfc7807-error-model.md)

---

## Quickstart (Under 5 Minutes)

```bash
git clone https://github.com/ldo11/api-contract-quality-lab.git
cd api-contract-quality-lab

# Run full JUnit 5 + REST Assured + WireMock + JSON Schema suite
mvn test
```

### Optional Local JMeter Smoke Run
```bash
mvn -q test-compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt
java -Dport=18080 -cp "target/classes:$(cat target/cp.txt)" com.ldo11.lab.LedgerApiServer &
jmeter -n -t perf/smoke.jmx -Jport=18080 -l target/jmeter-smoke.jtl
```

---

## Demo Evidence

- **Contract & Schema (`ContractSchemaTest`):** 3 tests validating `payment.schema.json`, `payments-page.schema.json`, and RFC 7807 `problem-details.schema.json`.
- **Security & Negative (`SecurityAndNegativeTest`):** 7 tests covering `401` missing token + security headers, `401` tampered bearer token, `403` insufficient scope, `403` cross-tenant BOLA/IDOR block, `400` negative/invalid fields without stack trace, `400` malformed JSON, and `413` oversized `>16KB` body.
- **Idempotency (`IdempotencyTest`):** 2 tests verifying replay returns identical ID (`X-Idempotent-Replay: true`) with no duplicate record and conflicting payload returns `409`.
- **Pagination (`PaginationTest`):** 4 tests verifying stable non-overlapping cursor traversal, boundary `limit=0/51 → 400`, empty unknown cursor, and URL-encoded cursor decoding.
- **WireMock Faults (`WireMockFaultTest`):** 6 tests simulating upstream `200` high-risk reject (`422`), `503`, `429`, missing-field JSON (`502`), non-JSON HTML (`502`), and timeout (`503`).
- **JMeter CI Smoke (`perf/smoke.jmx`):** 4 virtual users × 5 loops against `/api/health` and `/api/v1/payments?limit=5` with status & latency assertions, run in GitHub Actions with SHA-512 verification.

---

## AI Guardrails
- Contract schemas, RFC 7807 structures, and JMeter assertions are strictly deterministic.
- AI can help propose edge cases or negative payloads; human review + `mvn test` + CI decide merge readiness.
- Zero real financial data, PHI, PII, or credentials anywhere in the repo.

---

## Roadmap (Next)
- Add OpenAPI schema-conformance validator plugin asserting live responses directly against `openapi/ledger-api.yaml`.
- Add Pact consumer-driven contract example for the upstream risk service.
- Add retry/backoff policy verification scenarios for transient `429`/`503` responses.
