# BC-11 (`DRG-477`..`DRG-480`) — Revenue Recognition (ASC 606 / IFRS 15) Decision Brief

| Field | Value |
| --- | --- |
| **Status** | **Proposed Decision Brief (`NEEDS_OWNER (drg only)` — ZERO code, schema, or ADR mutations)** |
| **Linear Anchor & Scope** | `DRG-477` (`[BC-11-01]` Performance Obligations Anchor), covering `DRG-477`..`DRG-480` (`BC-11-01`..`BC-11-04`) |
| **Base Commit SHA** | `27d972cc` |
| **Related ADRs & Briefs** | [ADR-008](../adr/ADR-008-postgres-schema-per-service.md) (Accepted), [ADR-018](../adr/ADR-018-event-delivery-guarantees-idempotency.md) (Accepted), [ADR-025](../adr/ADR-025-saga-process-manager.md), [ADR-027](../adr/ADR-027-compensation-and-point-of-no-return.md), [drg-461-amendments-cotermination-decision-brief.md](drg-461-amendments-cotermination-decision-brief.md) |
| **Owner Approval Required** | `NEEDS_OWNER (drg only)` — see [§6](#6-needs_owner-drg-only-decision-table) |

---

## 1. Purpose & Critical Domain Disambiguation

This decision brief defines the code-grounded baseline and architectural forks for **BC-11 (Revenue Recognition under ASC 606 / IFRS 15 — `DRG-477`..`DRG-480`)** at commit `27d972cc`.

> **CRITICAL DISAMBIGUATION — `CAM` `obligation/` (`BC-07-06`) IS NOT ASC 606 `PerformanceObligation` (`BC-11-01`):**
> - In `contract-asset-management`, `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/obligation/ObligationType.java:3-6` defines strictly `{SLA, DELIVERABLE}`.
> - `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/obligation/Obligation.java:20-40` (`contract_obligations`) and `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/obligation/ObligationService.java:16-40` implement **`DRG-463 / BC-07-06`** (recording and fulfilling contractual SLAs/deliverables and publishing `OBLIGATION_FULFILLED_V1` at `backend/libs/common/src/main/java/com/opencrm/common/event/EventContractRegistry.java:513-514`).
> - Those rows carry **no** Standalone Selling Price (SSP), transaction-price allocation, satisfaction method (point-in-time vs ratable over-time), deferred/unbilled revenue balances, accounting period locks, or GL journal entries. **BC-11 MUST NOT conflate `contract_obligations` with ASC 606 / IFRS 15 `PerformanceObligation` accounting schedules.**

---

## 2. Verified Codebase Truth on `27d972cc`

1. **No BC-11 Revenue Recognition Service Exists:** `backend/services/` has 13 services and **zero `revrec-service`** or `revrec` schema (`docs/plans/drg-461-amendments-cotermination-decision-brief.md:21`, `docs/plans/drg-471-rate-usage-per-period-decision-brief.md:43`).
2. **`ADR-008` Schema-Placement Rule:** `docs/adr/ADR-008-postgres-schema-per-service.md:6,24-27` documents one schema per service and states `Does not authorize new schemas or a multi-DB split.` A new `revrec` schema requires an explicit ADR / `ADR-008` amendment.
3. **Q2R Saga Post-Pivot Hook (`order-service`):**
   - `backend/services/order-service/src/main/java/com/opencrm/order/saga/model/Q2rSagaStep.java:12,20` and `backend/services/order-service/src/main/java/com/opencrm/order/saga/model/Q2rSagaDefinition.java:18` model `IDENTIFY_OBLIGATIONS` as the **post-pivot `RETRIABLE` step** (after `CREATE_BILLING_SCHEDULE`).
   - `backend/services/order-service/src/main/java/com/opencrm/order/saga/port/OutboxSagaCommandPort.java:26` currently defers command dispatch until an ADR-026 command contract is ratified.
4. **Delivery Satisfaction Signal (`DRG-468` / `order-service` `V1_7`):**
   - `backend/services/order-service/src/main/resources/db/migration/V1_7__change_orders_and_delivery_audit.sql:25-70`, `backend/services/order-service/src/main/java/com/opencrm/order/audit/DeliveryMilestone.java:4-13` (`DELIVERED`, `ORDER_FULFILLED`), and `backend/services/order-service/src/main/java/com/opencrm/order/audit/DeliveryAuditService.java:33-145` record cryptographic SHA-256 evidence hashes for delivery completion — the factual satisfaction trigger needed for point-in-time recognition (`BC-11-03`). No outbox `DeliveryRecorded` event contract exists yet in `EventContractRegistry.java`.
5. **Amendment & Modification Accounting Gap (`DRG-461` & `DRG-480`):**
   - `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/AmendmentWorkflow.java:56` and `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/AmendmentDocumentService.java:9` orchestrate contract amendment documents.
   - However, `docs/plans/drg-461-amendments-cotermination-decision-brief.md:21,29` (`OQ-461-3`) confirms that amendment lifecycle events (`backend/libs/common/src/main/java/com/opencrm/common/event/AmendmentLifecycleEventCatalog.java:65,78`, `AMENDMENT_APPLIED`) remain `RESERVED` with no `ContractAmended` event and no BC-11 consumer.

---

## 3. Service Placement Options (`ADR-008` Analysis)

| Option | Description | Pros | Cons / Governance Impact |
| --- | --- | --- | --- |
| **Option A (Recommended) — Dedicated `revrec-service` + `revrec` Schema** | Create `backend/services/revrec-service` owning the `revrec` PostgreSQL schema, immutable accounting period ledger, SSP catalog/allocation engine, and `IDENTIFY_OBLIGATIONS` consumer. | Strict SOX / audit separation from operational CRM/CPQ mutations; clean `ADR-008` ownership; independent GL export & period-close locking. | Requires a new ADR / `ADR-008` amendment (`docs/adr/ADR-008-postgres-schema-per-service.md:6`), new Maven module, gateway routes, Entra identity, and CI stage. |
| **Option B — Co-Located Finance Service (`billing-revrec-service`)** | Combine BC-10 Billing and BC-11 Revenue Recognition in one finance deployable with separate packages/tables inside one schema. | Fewer deployables while billing and revrec both bootstrap; simplified reconciliation between billed vs recognized revenue. | Couples invoicing/vendor ACL changes to SOX-controlled recognition logic; harder to version and audit independently. |

---

## 4. Core Accounting & Technical Design Specifications (`BC-11-01`..`BC-11-04`)

### 4.1 SSP Allocation Math (`BC-11-02` / `DRG-478`)
- **Relative SSP Allocation:** For a contract with total transaction price $T$ (single currency, `BigDecimal`) and $n$ distinct `PerformanceObligation` lines with standalone selling prices $S_1, \dots, S_n$:
  - Raw share: $A_i = T \times \frac{S_i}{\sum_{j=1}^{n} S_j}$ computed at intermediate scale $\ge 10$, rounded to currency minor units (`RoundingMode.HALF_UP`).
  - **Penny-Reconciliation Invariant:** $\sum_{i=1}^{n} A_i$ MUST equal $T$ to the exact minor unit. Any rounding residual ($\pm 0.01 \times k$) MUST be deterministically assigned (policy choice in [§6](#6-needs_owner-drg-only-decision-table): largest-SSP obligation vs last obligation by `lineNo`).
- **Residual Method:** Permitted under ASC 606-10-32-34(c) ONLY when an obligation's SSP is highly variable or uncertain and all other obligations in the bundle have observable SSPs; residual allocation MUST fail closed if negative (`residual < 0`).
- **Single-Currency Isolation:** Allocation, recognition schedules, and journal entries are strictly per contract currency (zero mixed-currency 1:1 sums).

### 4.2 Period-Close & Accounting Lock Invariants (`BC-11-03` / `DRG-479`)
- **Immutable Accounting Periods (`OPEN`, `SOFT_CLOSED`, `LOCKED`):** Once a period transitions to `LOCKED`, **zero** recognition runs, adjustments, or backdated postings may write to that period (enforced both in service logic and via DB trigger / constraint).
- **Late Events & Catch-Up Posting:** A late `DeliveryRecorded` or `AmendmentApplied` event whose effective date falls inside a `LOCKED` period MUST post its adjustment into the **earliest `OPEN` accounting period** with an explicit `prior_period_adjustment` audit reference — NEVER mutating closed-period balances.
- **Double-Entry Balance Invariant:** Every generated journal batch MUST balance (`sum(debits) == sum(credits)` per currency) and link via immutable BC-20 audit trail to the triggering contract/delivery/amendment event.

### 4.3 Contract Modification Accounting Forks (`BC-11-04` / `DRG-480`)
Under ASC 606-10-25-12 through 25-13, when `AmendmentWorkflow` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/AmendmentWorkflow.java:56`) applies a contract change, BC-11 must classify the modification into one of three accounting treatments:
1. **Separate Contract** (distinct goods/services added at SSP) — new obligations tracked independently without altering existing allocations.
2. **Prospective (Termination of Old + Creation of New)** (remaining goods/services are distinct, price does NOT reflect SSP) — remaining unrecognized transaction price + incremental amendment consideration are reallocated across remaining unsatisfied obligations going forward; prior recognized revenue is untouched.
3. **Cumulative Catch-Up** (remaining goods/services are NOT distinct, e.g., single combined implementation deliverable) — recalculate measure of progress across the combined obligation and post a one-time catch-up adjustment in the current open period.

---

## 5. Cross-Context Integration Boundaries
- **From `order-service` (`Q2rSagaStep.IDENTIFY_OBLIGATIONS`, `backend/services/order-service/src/main/java/com/opencrm/order/saga/model/Q2rSagaStep.java:20`):** Receives `IDENTIFY_OBLIGATIONS` command (idempotent via `KafkaInbox`) and replies `OBLIGATIONS_IDENTIFIED` / `OBLIGATIONS_FAILED` (post-pivot `RETRIABLE`).
- **From `order-service` (`DRG-468`, `backend/services/order-service/src/main/java/com/opencrm/order/audit/DeliveryAuditService.java:33-145`):** Consumes future `DeliveryRecorded` / `OrderFulfilled` event to satisfy point-in-time performance obligations.
- **From `contract-asset-management` (`DRG-461`, `backend/libs/common/src/main/java/com/opencrm/common/event/AmendmentLifecycleEventCatalog.java:65`):** Consumes future `AmendmentApplied` (or `ContractAmended` per `OQ-461-2`) to trigger `DRG-480` modification accounting.
- **Distinct from `CAM` `Obligation` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/obligation/Obligation.java:20-40`):** `OBLIGATION_FULFILLED_V1` (`backend/libs/common/src/main/java/com/opencrm/common/event/EventContractRegistry.java:513-514`) may optionally serve as a milestone satisfaction input for deliverable-based obligations, but `CAM` `contract_obligations` remains contractual SLA/deliverable tracking only.

---

## 6. `NEEDS_OWNER (drg only)` Decision Table

All decisions below are **strictly unresolved** on `27d972cc`. Implementation MUST NOT start until `drg` closes these forks.

| # | Decision Topic | Unresolved Question for `drg` | Candidate Options (Informational Only — NOT Chosen) | Blocks |
| --- | --- | --- | --- | --- |
| **1** | **Service & Schema Placement (`ADR-008`)** | Adopt **Option A** (dedicated `revrec-service` + `revrec` schema via new ADR) or **Option B** (co-located `billing-revrec-service`)? | Option A (Recommended) vs Option B. | `DRG-477`..`DRG-480` module, Flyway schema, Entra workload identity. |
| **2** | **SSP Source of Truth & Rounding Residual Rule** | Where does authoritative SSP live (pricebook list price, dedicated SSP table in `revrec-service`, or pricing-service SSP catalog), and where is the penny-rounding residual assigned? | Dedicated versioned SSP table in `revrec` (fallback to list price) + deterministic assignment to largest-SSP line (tie-break: last `lineNo`). | `DRG-478` SSP allocation engine & unit/property tests. |
| **3** | **Default Modification Accounting Classification (`DRG-480`)** | How should standard SaaS seat/term amendments classify between Separate Contract, Prospective, and Cumulative Catch-Up — automated rule matrix (using SSP corridor tolerance e.g. ±X%) or explicit finance review flag? | Automated ASC 606 decision tree with configurable SSP corridor + Finance override audit vs Finance-approved classification per amendment. | `DRG-480` modification engine & `OQ-461-3` closure (`docs/plans/drg-461-amendments-cotermination-decision-brief.md:29`). |
| **4** | **Period-Close Authority & GL Export Format** | Which Entra role (`CFO` / `Admin` / future `Finance.Controller`) may lock accounting periods, and what GL export contract (CSV/JSON journal batch vs ERP API) is required in Wave 1? | `CFO` role for period close/lock + immutable double-entry JSON/CSV journal export first; ERP GL push deferred behind ACL. | `DRG-479` period-close RBAC & GL export schema. |

---

## 7. Honest Disclosures

- **Zero code, schema, config, or ADR changes** were made in this brief.
- **Notion MCP unavailable (`HTTP 401`):** Grounded strictly in committed files at `27d972cc`.
- **GitNexus (`GITNEXUS_ABSENT` in `w03`):** Every `path:line` citation was verified programmatically against `git show 27d972cc:<path>` (`0` errors).
