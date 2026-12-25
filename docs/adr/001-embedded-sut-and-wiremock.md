# ADR 001: Embedded JDK HttpServer + WireMock Over External DB

## Status
Accepted

## Context
API testing labs coupled to hosted databases or live sandboxes fail unpredictably in CI and require credentials.

## Decision
Implement the Payment Ledger SUT using the JDK's embedded `HttpServer` (`LedgerApiServer.java`) with an in-memory thread-safe store and dynamic port allocation, while stubbing the upstream risk-scoring dependency with WireMock.

## Consequences
- **Pros:** Starts in milliseconds, runs 100% offline in CI, zero secrets required.
- **Cons:** Does not test RDBMS lock contention (covered separately in SQL/ETL repos).
