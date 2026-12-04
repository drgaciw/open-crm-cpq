# Delegated decisions: DRG-469 activation forks (OQ1–OQ11) — 2026-12-03

**Status:** Decided under explicit project-owner delegation on 2026-12-03. Adoption takes effect when this record merges to `main`. This record does not change Linear status.

## Authority

On 2026-12-03, at about 6:39 PM CT, the owner (drg) chose **"DRG-469, decision model (Recommended)"**. That option read: *"Settle OQ1–OQ11 with the brief's recommendations as yesterday (including the registry GO), then fan out test-first draft PRs."*

This is the owner's GO under OQ1 for **one** new registry contract: `SubscriptionActivated` v1, produced by contract-asset-management.

The model applied is the Recommended (Proposed) column of [`story-drg-460-469-activation-decision-brief.md`](story-drg-460-469-activation-decision-brief.md). Facts newer than the brief (2026-11-06) refine three rows, and each refinement is marked.

Precedent for this kind of delegation:
- [`delegated-drg-635-decisions-2026-12-02.md`](delegated-drg-635-decisions-2026-12-02.md), if merged
- [`delegated-renewals-amendments-decisions-2026-10-17.md`](delegated-renewals-amendments-decisions-2026-10-17.md)

**This is a delegated adoption, not a CPQ Decision score.** No PASS is claimed. It scopes DRG-469 only. DRG-460's AC rows (OQ9, OQ10) are recorded as unchanged.

## Facts newer than the brief

Read on `main` at `da96bb2ff7504c4eca636f4d256027f88dd12034` and in Linear on 2026-12-03:

- **DRG-665 is Done.** `contract_lines` exists (CAM `V1_16`), along with `ContractLine` and `ContractLineRepository.findByTenantIdAndAcceptedLineUuid`.
- **DRG-460 is Done in Linear, but `main` has no entitlement ledger.** There is no entitlement table, no `ListEntitlements`, and no `EntitlementProvisioned` registry entry. `EmptyEntitlementLookup` is still the only `EntitlementLookup`.
- **`SubscriptionActivated` does not exist on `main`.** The registry has no entry and no producer.
- **`SubscriptionDto` has no lines, billing period or ramp schedule.** The ramp schedule is served by its own read (`RampScheduleDto`).
- **There are two PENDING→ACTIVE sites:** `SubscriptionService.activate` (HTTP) and `ErpSyncJob`, after a successful simulated ERP sync.

## Decisions

| ID | Decision |
|---|---|
| OQ1 | **A.** Owner GO for `SubscriptionActivated` v1 only. Under option C it is registered PUBLISHED with its first producer, in its own commit. No `EntitlementProvisioned`, no `ActivateSubscription` command and no rejection reply are registered. |
| OQ2 | **A, refined.** The target order stays contract → entitlement → subscription → asset link. Because `main` has no entitlement ledger, DRG-469 v1 neither waits for one nor invents an entitlement step. The step is inserted when DRG-460's ledger actually lands. |
| OQ3 | **A.** The QuoteAccepted strangler stays in place, with no command path. `SubscriptionActivated` is emitted at the PENDING→ACTIVE transition, from one shared service-layer point used by both the HTTP and `ErpSyncJob` paths. The payload's `activationSource` is `API` or `ERP_SYNC`. |
| OQ4 | **A, refined.** Each line carries `acceptedLineUuid`, plus the canonical `contractLineId` when a `contract_lines` row exists, otherwise null. No ids are synthesized. |
| OQ5 | **A.** One event per actual transition, with the subscription number as the outbox key and a stable `eventId`. Activating an already-ACTIVE subscription emits nothing, and the existing HTTP behaviour for that case is unchanged. |
| OQ6 | **A.** The status change and the outbox row commit in one transaction. If the outbox write fails, the activation rolls back. There is no compensation. |
| OQ7 | **A.** `tenantId` comes from `subscriptions.tenant_id` and is nullable, never fabricated. `customerId` stays the external string, and `customerAccountId` is included when present. `subscriptionModel` is left to DRG-668. |
| OQ8 | **A.** `ContractExecuted` stays RESERVED. |
| OQ9 | Unchanged. This row is DRG-460 scope, and no entitlement status set is adopted here. |
| OQ10 | Unchanged. This row is DRG-460 scope, and no `ListEntitlements` API is built here. |
| OQ11 | **A.** No flag flips: `legacy-acceptance-write-enabled` stays off and ERP sync is unchanged. No front-end changes, no dual-read and no Jev. |

`Owner decision: delegated to the Decision model (drg, 2026-12-03 ~6:39 PM CT)` applies to OQ1–OQ8 and OQ11.

## AC-2 read slice (D-469-R*)

| ID | Decision |
|---|---|
| D-469-R1 | `GET /api/v1/subscriptions/{id}` is extended additively through the DTO (ADR-006). No new endpoint, renamed field or changed type. |
| D-469-R2 | The new fields are `lines[]` (`acceptedLineUuid`, `contractLineId?`), the billing period or term from data that already exists, and `rampSchedule`, which reuses `RampScheduleDto`. Nothing is fabricated, and no column is added for a missing billing period. |
| D-469-R3 | The list endpoints are unchanged, and the new fields load only on the single-subscription read, so they add no N+1 queries. |
| D-469-R4 | No write paths, migrations or flags. Front-end changes only where a contract-parity test requires them. |

## Delivery

DRG-469 is delivered in two test-first draft PRs:
- AC-1: `SubscriptionActivated` v1.
- AC-2: the GetSubscription read.

Each PR records its RED and GREEN CI run ids.

## Not done here

- DRG-469 is not marked Done, and no PASS is claimed.
- No consumer of the new topic is added.
- `ContractExecuted` stays RESERVED.
- DRG-460's ledger is not built. Its Done state should be reconciled by the owner.
- DRG-668's fields are not added.
- No flag is flipped and nothing is deployed.
