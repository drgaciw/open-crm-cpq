# DRG-303 — Observability baseline (BC-00-05): what is left after the HTTP correlation filter — Decision brief

**Status:** Proposed
**Story:** DRG-303 ([BC-00-05] Observability baseline: traces, metrics, structured logs). Parent DRG-277.
**Owner decision:** ____ (words) at ____ (time)
**Base:** `main` at `976662c3`.

> Filed by a Claude Code session at drg's request. This is not an owner decision or approval. The status stays
> **Proposed** until drg accepts it (G07).

---

## 1. Summary

The same draft PR adds one shared-library piece: `CorrelationIdFilter` in `libs/common`. It closes the HTTP part of
AC1. The rest of the story needs choices that a loop lane should not make alone: new dependencies, a log format
change in every service, a definition of "command handler", and a tenant source. This brief lists those choices.

## 2. Acceptance criteria against `main` (`976662c3`)

| AC | Verdict on `main` | Evidence |
| --- | --- | --- |
| AC1 correlationId across HTTP and broker hops | **Broker: met. HTTP: missing** (this PR adds it) | Broker: `OutboxEventPublisher.java:70-72` writes the active `EventCorrelation` into the outbox row; `OutboxRelayPublisher.java:184` sends it as a header; `EventCorrelationRecordInterceptor.java:30-32` reopens it on consume. Test `EventCorrelationTest`. HTTP: no filter reads `X-Correlation-Id`; only two controllers read it by hand (`AmendmentController.java:112`, `DocumentApplyController.java:46`). |
| AC2 every command handler emits duration and outcome metrics | **Not met** | No `@Timed`, `@Observed` or `Timer.builder` in `backend/` main code. Only ad hoc counters exist (`DocumentApplyOrchestrator.java:423,544,638`; outbox and dead-letter metrics in `libs/common/.../event/OutboxMetrics.java`, `DeadLetterMetrics.java`). |
| AC3 logs are structured JSON with tenantId and correlationId | **Not met** | No `logging.structured.*` property, no `logback*.xml`, no JSON encoder in any service. No `MDC.put` anywhere on `main`; the `GlobalExceptionHandler`s read `MDC.get("traceId")`, which nothing sets. |
| Story goal: OpenTelemetry tracing through gateway, services, outbox, broker | **Not met** | No `micrometer-tracing`, `opentelemetry` or `brave` dependency in any `pom.xml`; no `management.tracing.*` property. |

## 3. What the draft PR does (no decision needed)

- `libs/common/.../web/CorrelationIdFilter.java`: takes the inbound `X-Correlation-Id`, or mints a UUID when it is
  missing or is not a plain token of at most 128 characters `[A-Za-z0-9._:-]`. It puts the id in the MDC as
  `correlationId`, opens an `EventCorrelation` scope so outbox events carry it to Kafka, and echoes it in the
  response header. It clears both when the request ends.
- `CorrelationIdAutoConfiguration`: registers it in every **servlet** service ahead of Spring Security (order
  `HIGHEST_PRECEDENCE + 10`). The reactive gateway does not get it. The gateway does not strip the header
  (`IdentityRelayFilter` strips identity headers only), so a caller's id passes through.
- Behaviour change: an event published while serving an HTTP request, with no explicit scope in the producer, now
  carries the request's correlation id. Before, it started its own chain (correlation id = its event id).
  Producers that open their own scope (for example with a quote UUID) still win, because scopes nest.

## 4. Decisions for drg

### D1. Tracing: Micrometer Tracing with the OpenTelemetry bridge?

- **Option A (recommended):** add `micrometer-tracing-bridge-otel` and `opentelemetry-exporter-otlp` to every
  service that already has actuator. Boot then propagates W3C `traceparent` over HTTP, and Spring Kafka observation
  can carry it over the broker. Sampling and endpoint come from `management.tracing.*` and
  `management.otlp.tracing.endpoint`.
- **Option B:** keep correlation ids only (this PR) and defer tracing.
- Gates: new dependencies (C10 needs a reason), and a collector endpoint is a deploy (G02). The exporter should be
  off by default until a collector exists.
- Open question: should `correlationId` equal the trace id, or stay a separate business id? This brief proposes
  **separate**: the trace id changes per root span; `correlationId` may be a quote UUID.

### D2. JSON logs: which format, and where is it switched on?

- Boot's built-in structured logging (`logging.structured.format.console=ecs` or `logstash`) needs no new
  dependency. MDC entries (`correlationId`, later `tenantId`) appear as JSON fields.
- Choice 1: format, **ECS** or **Logstash**.
- Choice 2: always on, or only in a profile (for example not in `dev`, where plain text is easier to read)? Setting
  it in `libs/common` through an `EnvironmentPostProcessor` would change all 12 services at once; setting it per
  service touches 12 `application.yml` files.

### D3. tenantId: from where?

- `QuoteAcceptedEvent` already carries an interim tenant: the Entra `tid` claim, per deployment, not a customer
  tenant (ADR-016, DRG-632, ADR-036). Putting that in every log line would label logs with a value that ADR-036 says
  is not a real tenant.
- Choice: log the JWT `tid` as `tenantId` now (in `libs/security`, after authentication), or wait for the real
  tenant model (DRG-632).

### D4. "Every command handler": what counts?

- The services have no common command-handler type. Candidates:
  - **(a)** every `@RestController` write endpoint: Boot already records `http.server.requests` with duration and
    `outcome`/`status` tags once actuator is on. Accepting this would make AC2 mostly a documentation item.
  - **(b)** a `@Observed` or `Timer` on named application-service methods (quote submit, approve, configure commit,
    document apply). This needs a named list.
  - **(c)** Kafka listeners too: Spring Kafka's `observationEnabled` gives duration per listener.
- Recommendation: (a) plus (c) for the baseline; (b) only for the lifecycle commands drg names.

## 5. Not verified

- The filter was tested in `libs/common` only (unit tests and context-runner tests). No service was booted with
  it, and no end-to-end request through the gateway was traced.
- The GitNexus index is stale relative to `main`; impact was checked for `EventCorrelation` (MEDIUM, used, not
  changed).
