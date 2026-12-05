# DRG-626: consumer hook for amendment events (post-#683). Decision brief

**Status:** Proposed. `Owner decision: ___ (drg, time)`

**Story:** [DRG-626](https://linear.app/drgamtd-workspace/issue/DRG-626). The story asks for a consumer hook so that S6 amendment events (the contract from #683) drive the S4 document apply path (#685). Related: [DRG-582](https://linear.app/drgamtd-workspace/issue/DRG-582) (S4, In Review).

**Base:** `origin/main` at `84e4ed31`. All facts below were verified by reading code at that commit.

**Outcome of this pass:** blocked. No code was written. Any hook that does what the story asks would do one of three things: publish a new S6 event surface, enable document-path routing, or call apply, which is held. Each of these is an open owner fork or a hold under AGENT.md. This brief lists the forks so that a later code story can be scoped once drg rules.

## What this brief does not do

- It does not register a topic, contract, producer or `@KafkaListener`.
- It does not set `opencrm.amendment.routing.document-path-tenants`.
- It does not change `AmendmentRoutingFlag.decide` or `AmendmentRoutingDecision`.
- It does not lift or work around `ASSET_LIFECYCLE_HOLD`, the legacy acceptance asset writer, or the effective-activation job (AGENT.md, DRG-652 holds 1–3).
- It does not add a Flyway migration.
- It does not adopt any option from the DRG-941 netMonthly brief (#1209).
- It does not change any Linear status.

## Facts on main

| Fact | Evidence |
|---|---|
| The eight S6 lifecycle events are reserved only. They have no topic, no producer and no registry entry. | `backend/libs/common/src/main/java/com/opencrm/common/event/AmendmentLifecycleEventCatalog.java:15-21` (class Javadoc), `:55-70` (every entry uses `reserved(...)`) |
| `KafkaTopics` has no lifecycle topic. The only amendment topics are the S2 audit topic and `cpq.asset.amended`. | `KafkaTopics.java:63` (`cpq.amendment.document.audit`), `:83` (`cpq.asset.amended`) |
| The S2 audit event cannot signal EXECUTED. Its payload carries ids, sequence, number, digest and correlation, and no document status. | `EventContractRegistry.java:199-202`; `dto/AmendmentAuditEvent.java:10-11` |
| CAM consumes acceptance only through `QuoteAcceptedEventConsumer`, and that consumer always routes to legacy apply. A non-legacy decision throws `"document path is not built"`. | `contract-asset-management/.../event/QuoteAcceptedEventConsumer.java:86-107` |
| The routing decision is hard-wired to `LEGACY`. The tenant flag defaults to empty. | `event/AmendmentRoutingFlag.java:68-71`, `:36-38`; `event/AmendmentRoutingDecision.java` (single constant) |
| Apply refuses non-EXECUTED documents. It holds asset work with `ASSET_LIFECYCLE_HOLD`, and `AssetLifecycleReadiness.isReady()` has no runtime switch. | `documents/apply/DocumentApplyOrchestrator.java:146-151`, `:298-299`, `:320`; `documents/apply/AssetLifecycleReadiness.java:12`; #749 (merged) |
| The tenant prerequisites named in `docs/plans/cpq-next-wave-readiness-20261101.md` §"DRG-626 event hook prerequisites" are now met. | DRG-630 Done; DRG-631 Done. The event's top-level `tenantId` is read at `QuoteAcceptedEventConsumer.java:137-139`. |
| CAM migrations now run through `V1_25`. The `V1_16`–`V1_21` reservation in the DRG-582 brief (OQ-582-11) has been consumed by other work. Any durable park table needs a fresh number allocated by drg. | `contract-asset-management/src/main/resources/db/migration/` (latest file is `V1_25__create_asset_lifecycle_changes.sql`) |

## Why the "default-off recorder" option was not built

The lane brief allowed one route if it enabled no held path: a consumer that records amendment events and acknowledges them idempotently, default off. That route was examined and ruled out for three reasons:

1. **There is nothing to consume.** No amendment lifecycle topic or producer exists. To subscribe, a listener must first get a topic and a registry entry. That is OQ-582-8 option B ("starts event surface without S6 auth"), which is still open.
2. **Acknowledge-and-drop is ruled out in writing.** The readiness doc says that routing a held document "must retain #749's audited hold, not fall through to legacy subscription creation or mark the inbox successfully handled while losing required work". A listener that claims the `KafkaInbox` and does not apply loses that work.
3. **Parking the work durably needs a new table and migration.** The migration number is drg's to allocate (see the facts table).

A hook on `QuoteAcceptedEvent` that routes to `DOCUMENT_PATH` was also ruled out. It is the OQ-582-9 routing fork, and it calls apply, which is held. Acceptance is also not EXECUTED (fork D).

## Forks for drg

Each fork is Proposed, and each recommendation below is a proposal. `Owner decision: ___ (drg, time)` applies to every row.

### A. Trigger source

| Option | Effect |
|---|---|
| **A1. New S6 lifecycle topic carrying `AmendmentExecuted` (Recommended, Proposed)** | This matches the #683 contract and triggers on EXECUTED, not acceptance. It needs catalog `RESERVED` → `PUBLISHED`, a `KafkaTopics` constant and an `EventContractRegistry` entry, and a producer at the EXECUTED transition (outbox, same transaction). |
| A2. `QuoteAcceptedEvent` plus `amendmentDocumentId`, with `DOCUMENT_PATH` routing | Reuses the existing topic. But acceptance can come before signature or EXECUTED, so apply would refuse with `NOT_EXECUTED` or the trigger would bypass signing. It also needs OQ-582-9 B. |
| A3. Reuse `cpq.amendment.document.audit` | Not viable without a payload change. The event has no status. |

### B. Producer and registry ownership

| Option | Effect |
|---|---|
| **B1. Separate story owns the producer and registry; DRG-626 owns only the CAM consumer (Recommended, Proposed)** | Follows the readiness doc: "keep the producer contract/registry owner separate from the CAM consumer owner". |
| B2. DRG-626 owns both | One PR touches libs/common and CAM. A wider blast radius. |

### C. Behaviour while apply is held

| Option | Effect |
|---|---|
| **C1. Park: write a durable `amendment_apply_request` row (pending, keyed by `eventId` and `documentId`), commit the inbox claim in the same transaction, and drain only after drg separately lifts the hold (Recommended, Proposed)** | No work is lost, and the inbox is not acknowledged without a record. Needs a migration number from drg. |
| C2. Leave the message uncommitted or retry until the hold lifts | Blocks the partition. Retry storms. |
| C3. Call apply and let `ASSET_LIFECYCLE_HOLD` audit it | The orchestrator audits the hold, but the inbox is consumed and the work is lost. This conflicts with the readiness doc. |

### D. EXECUTED and signature gate

The hook must call apply only for EXECUTED documents. With A1 this holds by construction. With A2 it needs an explicit check and a park state. Recommended: A1. Owner confirmation: ___.

### E. Money semantics (DRG-941)

Every Update or Add applied through the hook inherits whichever netMonthly option drg picks in #1209 (a/b/c). The hook story should not start until that brief is decided, or it should state that it inherits the current behaviour. Owner: ___.

### F. Routing flag and rollout

The routing flag stays empty or OFF in the code story (OQ-582-9 A). Turning it on is a separate G03 decision, after DRG-625.

## Acceptance list for the later code story (draft)

This list reuses the readiness doc's hook acceptance and adds DoD P07:

- Flag off: legacy behaviour is byte-for-byte unchanged. Existing `QuoteAcceptedEventConsumerTest`, `QuoteAcceptedEventRoutingTest` and the Kafka IT pass unchanged.
- Tenant and document ownership are authoritative. Missing, malformed or cross-tenant events are rejected to the DLT without revealing that a document exists.
- `KafkaInbox` idempotency: a redelivered event is a no-op.
- The transaction is atomic with the outbox. A park row and the inbox claim commit together.
- A held document is parked (C1), never acknowledged-and-dropped, and never sent to legacy subscription creation.
- **P07 replay test:** replaying the same `AmendmentExecuted` (same `eventId`, then a new `eventId` with the same document and digest) yields one ledger outcome per unit, and the second outcome is `REPLAY`. Partial-failure integration test: unit 2 blocked, then the event is redelivered.
- Log and metric evidence: a counter for parked, applied and rejected events, and the alert `document path selected` kept at zero while the flag is off.
- Red-first tests (C03) for each item above.

## Owner gates

- G07 / OQ-582-8: the S6 event surface (fork A, fork B).
- OQ-582-9 / G03: the routing flag (fork F).
- AGENT.md DRG-652 holds: apply stays held (fork C).
- DRG-941 / #1209: money semantics (fork E).
- Migration number for the park table (fork C1).

`Owner decision: ___ (drg, time)`
