# DRG-500 — BC-17-01 event-stream projection store: decision brief

**Status:** Proposed
**Story:** DRG-500 ([BC-17-01] Event-stream projection store), epic DRG-297 (BC-17 Revenue Intelligence)
**Owner decision:** ____ (words) at ____ (time)
**Base:** `main` at `84e4ed31`. No code changes in this brief.

> Filed by a Claude Code session at drg's request. This is not an owner decision or approval. The status stays
> **Proposed** until drg accepts it (G07).

---

## 1. Summary

DRG-500 asks for consume-only projections of quote, pricing, governance and contract events, so that analytics
never queries operational stores. Its acceptance criteria are:

| AC | Verdict on `main` | Why it is not just code |
| --- | --- | --- |
| AC1 projections rebuild from replay | **Not met.** No BC-17 code, schema, consumer or projection exists | A rebuild needs its own consumer group, a home for the projection tables, and topic retention long enough to replay from. Each is an owner decision (§3) |
| AC2 lag is monitored | **Met for existing consumers**, not for a projection consumer that does not exist yet | The meter is free (Spring Boot). Alerting depends on Prometheus scraping, which is still undecided |

BC-17 is a new bounded context. Hosting it needs a placement decision (new service and schema, or a host service),
and every option adds a new Kafka consumer group to deploy config. Under the lane rules and the holds in
[AGENT.md](../../AGENT.md), that is a decision for drg, not something to build around. This brief states the facts
and proposes defaults.

## 2. What `main` does today (verified at `84e4ed31`)

### 2.1 No BC-17 code

- No module, package, table or ADR named analytics, revenue intelligence or projection store. ADR numbers
  ADR-019 to ADR-022 are reserved (`docs/adr/README.md:27`). No ADR covers BC-17.
- Backend services are listed in `backend/pom.xml`. None is an analytics service.

### 2.2 Events that exist to project

From `backend/libs/common/src/main/java/com/opencrm/common/event/EventContractRegistry.java`:

| Area | PUBLISHED (has a producer) | RESERVED (no producer yet) |
| --- | --- | --- |
| Quote | `QuoteCreated` (:316), `QuoteLineAdded` (:371), `QuoteExpired` (:324), `QuoteAccepted` (:114), `RampApprovalBindingChanged` (:122) | none |
| Pricing | `LinesPriced` (:349), `ContractedPriceRecorded` (:353), `PricingProcedureReleased` (:344), `PriceBookPublished` (:299), `DiscountApprovalRequired` (:117) | `PriceCalculated` (:206), `RuleSetPublished` (:219) |
| Governance | `PolicyDefined` (:279), `QuoteEvaluated` (:283), `ApprovalRequested` (:287), `ApprovalGranted` (:328), `ApprovalRejected` (:335), `ApprovalEscalated` (:339), `ExceptionRecorded` (:291), `DecisionRecorded` (:363), `QuoteApprovalRejected` (:195) | `ApprovalStepDecided` (:213), `ApprovalOutcomeCompleted` (:216) |
| Contract | `SignatureCompleted` (:307), `SubscriptionActivated` (:191), `RampApplied` (:181), `SubscriptionRenewalEligible` (:148), `AmendmentAuditRecorded` (:200), asset events (:247-:263) | `ContractExecuted` (:209) |

So a first projection can be built on PUBLISHED contracts only. `ContractExecuted` and `PriceCalculated` have no
producer.

### 2.3 Nothing flows today

- The outbox relay is opt-in: `opencrm.outbox.relay.enabled`, default `false`
  (`OutboxRelayAutoConfiguration.java:50`, `OutboxHealthIndicator.java:14`). ADR-018 notes it "has never run", so
  every producer schema holds an unpublished backlog (`docs/adr/ADR-018-event-delivery-guarantees-idempotency.md:70`).
- A projection consumer would receive nothing in any environment until the relay is enabled. That is a G03 flag
  decision per environment, and it also replays the backlog to existing consumers.

### 2.4 Replay

- Existing consumers each use one group id per service and `auto-offset-reset: earliest`, for example
  `quote-service/src/main/resources/application.yml:43-44` (`quote-service-renewal`), `crm-service` (:64),
  `approval-routing` (:39), `contract-asset-management` (:39).
- Consumers are idempotent through `KafkaInbox` (ADR-018 D6). The offset reset procedure is
  `docs/runbooks/event-operations.md:121` (`--reset-offsets --to-latest` only).
- **Retention on non-DLT topics is not set anywhere.** Only `*.DLT` retention is decided
  (`event-operations.md:50`). A "rebuild from replay" can only go back as far as the broker default retention. This
  is the same residual as DRG-300 §2.3.
- A rebuild must reset only the projection's offsets. Sharing a group id with an operational consumer would replay
  that consumer's side effects too (document jobs, subscriptions, CRM updates). So the projection needs **its own
  consumer group**.

### 2.5 Lag

- Spring Boot binds `kafka.consumer.fetch.manager.records.lag.max` on every consumer factory. ADR-018 D10 says
  "nothing to build" (`ADR-018:489`), and `DeadLetterTriageIntegrationTest.java:122` asserts the meter exists.
- The runbook already has the alert: `records.lag.max > 1000` for 10 min, ticket (`event-operations.md:31`, `:48`).
- `/actuator/prometheus` needs a token, so metrics are not scraped today
  (`docs/forge/40-owner-decisions-adr-016-018.md:54`). Until that decision lands, lag is measured but not alerted on
  for any consumer.

### 2.6 Tenancy

- The event envelope has no `tenantId` header (DRG-300 brief §2.2, D-C). Some payloads carry a tenant, many do not.
- ADR-036 (account tenant ownership) is Proposed and "does not authorize any code" (`ADR-036:16`). Today's `tid` is
  one value per deployment (`ADR-036:26`).
- Any read endpoint over a projection must enforce tenant scoping (DoD C17/P03). A projection keyed on a tenant that
  the events do not reliably carry cannot do that honestly yet.

## 3. Decisions for drg

**D-1. Placement of BC-17 (G07, ADR).**
- (a) **New `analytics-service`** with its own `analytics` schema (ADR-008 one-schema-per-service) and its own consumer
  group. Cleanest fit for "consume-only, never queries operational stores". Adds a module, a compose service, a
  schema in `init-db.sql`, a gateway route and k8s manifests (G02).
- (b) Host BC-17 as a package inside an existing service (for example quote-service) with a separate `analytics`
  schema and a separate group id. No new deployable, but the analytics tables live inside an operational service's
  process and database role, which weakens the "never queries operational stores" goal and ADR-008's one schema per
  service rule.
- (c) Projection engine as a library (`libs/common` or a new `libs/projection`), hosted by (a) later.
- **Proposed default: (a)**, recorded as a new ADR (BC-17 placement). (c) is a reasonable first step for the code, but
  it should follow the ADR so the library's shape matches the host.

**D-2. Consumer group (hold).** One new group, for example `analytics-projections`, separate from every operational
group, with `auto-offset-reset: earliest`. **Proposed default: yes**, added to deploy config only with D-1.

**D-3. Rebuild semantics (AC1).**
- (a) **Truncate and replay**: a rebuild command truncates the projection tables, resets the projection group's
  offsets to earliest (or to a datetime), and re-consumes. Each projection row records the last applied
  `(topic, partition, offset)` so a replay is idempotent.
- (b) Shadow rebuild: replay into versioned tables, then swap.
- **Proposed default: (a)** for the first slice. (b) when a projection is large enough to need zero downtime.
- The runbook gains a worked `--to-earliest` / `--to-datetime` reset for the projection group.

**D-4. Topic retention (G02/G04).** Replay only works inside retention. Options: broker default; a fixed window (for
example 90 days) on the topics BC-17 projects; or compacted snapshot topics. **Proposed default:** set an explicit
retention per projected topic, value chosen by drg, documented beside the DLT retention in `event-operations.md`.
A rebuild older than retention is not possible without a backfill, which is G04.

**D-5. Lag (AC2).** **Proposed default:** reuse the existing `records.lag.max` meter and alert for the new group, and
add one projection-specific gauge, `opencrm.analytics.projection.staleness` (now minus the last applied
`occurredAt`), so lag is visible in time as well as records. Alerting still depends on the Prometheus scraping
decision (`40-owner-decisions-adr-016-018.md` §4).

**D-6. Relay and tenancy prerequisites.** The relay flag (G03, per environment) and the `tenantId` envelope work
(DRG-300 D-C, ADR-036) gate any useful projection and any tenant-scoped read endpoint. **Proposed default:** the first
slice builds and tests the projection with Testcontainers Kafka only, exposes no HTTP endpoint, and waits for both
before any read API.

## 4. First slice once accepted

1. ADR for BC-17 placement (D-1), Accepted.
2. Module skeleton, `analytics` schema with Flyway `V1`, consumer group (D-2), all off by default.
3. One projection on PUBLISHED contracts: a quote fact table from `QuoteCreated`, `QuoteLineAdded`, `LinesPriced`,
   `QuoteEvaluated`, `ApprovalGranted`/`ApprovalRejected`, `QuoteAccepted`, `QuoteExpired`. Each row stores its last
   applied offset per partition.
4. Rebuild command and integration test: produce N events, project, truncate, replay, assert equal state (AC1).
5. Lag: assert the Boot meter for the new group and the staleness gauge (AC2).

## 5. Integration point for DRG-502 (BC-17-03, erosion report)

DRG-502 needs guidance vs realized price per segment and product family, by quarter. It should read the quote fact
projection above, not the pricing or quote schemas. Two gaps to note there:
- "Realized" price: `ContractedPriceRecorded` and `LinesPriced` are PUBLISHED; `PriceCalculated` and
  `ContractExecuted` are RESERVED with no producer.
- Segment comes from `TerritoryAssigned` (crm), so the projection would also consume that topic.

Until D-1 is decided, DRG-502 should keep its own logic behind a port (a reader interface over "quote price facts")
so it can move onto the projection store without changing its calculation.

## 6. Owner gates

- G07: acceptance of this brief and of the BC-17 placement ADR (D-1).
- G02: new deployable, consumer group in deploy config, gateway route, k8s manifests, topic retention (D-1, D-2, D-4).
- G03: outbox relay enable per environment (D-6).
- G04: any backfill older than retention (D-4).
- No flags, secrets, data or workflow files are touched by this brief.
