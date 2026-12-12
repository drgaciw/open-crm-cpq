# BC-10 (`DRG-473`..`DRG-476`) — Billing & Invoicing ACL Decision Brief

| Field | Value |
| --- | --- |
| **Status** | **Proposed Decision Brief (`NEEDS_OWNER (drg only)` — ZERO code, schema, or ADR mutations)** |
| **Linear Anchor & Scope** | `DRG-473` (`[BC-10-01]` Billing Schedule / ACL Anchor), covering `DRG-473`..`DRG-476` (`BC-10-01`..`BC-10-04`) |
| **Base Commit SHA** | `27d972cc` |
| **Related ADRs & Briefs** | [ADR-008](../adr/ADR-008-postgres-schema-per-service.md) (Accepted), [ADR-018](../adr/ADR-018-event-delivery-guarantees-idempotency.md) (Accepted), [ADR-025](../adr/ADR-025-saga-process-manager.md), [ADR-026](../adr/ADR-026-command-messages.md), [ADR-027](../adr/ADR-027-compensation-and-point-of-no-return.md), [drg-471-rate-usage-per-period-decision-brief.md](drg-471-rate-usage-per-period-decision-brief.md) |
| **Owner Approval Required** | `NEEDS_OWNER (drg only)` — see [§5](#5-needs_owner-drg-only-decision-table) |

---

## 1. Purpose & Non-Authorization Notice

This decision brief establishes the code-grounded architectural baseline for **BC-10 (Billing, Invoicing, Tax & Payment ACL — `DRG-473`..`DRG-476`)** against repository commit `27d972cc`. It authorizes **no** new service, PostgreSQL schema, Flyway migration, Kafka topic, event contract promotion, gateway route, feature flag, or vendor SDK integration until `drg` closes the unresolved decisions in [§5](#5-needs_owner-drg-only-decision-table).

---

## 2. Verified Codebase Truth on `27d972cc`

1. **No BC-10 Billing Service Exists:** `backend/services/` contains exactly 13 services (`ai-service`, `approval-routing`, `authorization-service`, `configuration-engine`, `contract-asset-management`, `crm-service`, `document-generation`, `gateway-service`, `order-service`, `pricebook-service`, `pricing-service`, `product-service`, `quote-service`) — there is **no `billing-service`** and **no `billing` PostgreSQL schema** (`docs/plans/drg-471-rate-usage-per-period-decision-brief.md:43`).
2. **`CAM` `ErpAdapter` Is ERP Subscription Sync Only — NOT Billing:**
   - `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/acl/ErpAdapter.java:16-35` is a rate-limited stub (`@RateLimiter(name = "erpSync")`, simulated `Thread.sleep(500)`) that syncs a `Subscription` record to a legacy ERP ID.
   - It is invoked during API activation (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/service/SubscriptionService.java:69-81`) and asynchronous ERP retry polling (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/scheduler/ErpSyncJob.java:1-9`, `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/domain/ErpSyncStatus.java:4-20`).
   - It performs **zero** billing schedule generation, proration invoicing, tax determination, payment collection, dunning, or credit-memo accounting.
3. **`ADR-008` Schema-Placement Constraint:**
   - `docs/adr/ADR-008-postgres-schema-per-service.md:6` explicitly states: `Does not authorize new schemas or a multi-DB split.`
   - `docs/adr/ADR-008-postgres-schema-per-service.md:24-27` mandates one schema per service (`crm`, `pricing`, `product`, `quote`, `configuration`, `approval`, `document`, `contract`, `ai`, `orders`) with zero cross-schema table joins. Creating a new `billing` schema requires a new ADR or `ADR-008` amendment approved by `drg`.
4. **Upstream Signals Already Landed vs Still Missing on `27d972cc`:**
   - **Usage Rating (`DRG-471` / `BC-09-03`):** `docs/plans/drg-471-rate-usage-per-period-decision-brief.md:30,147` defined the `UsageRated` v1 outbox handoff to BC-10. On `27d972cc`, `USAGE_RATED_V1` is now `PUBLISHED` (`backend/libs/common/src/main/java/com/opencrm/common/event/EventContractRegistry.java:571-572`, topic `cpq.contract.usage.rated` at `backend/libs/common/src/main/java/com/opencrm/common/event/KafkaTopics.java:189`) and emitted transactionally by `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/persistence/OutboxUsageRatedEventPublisher.java:19-31` — while `opencrm.outbox.relay.enabled` stays `false` and **no BC-10 consumer exists**.
   - **Order Delivery Milestones (`DRG-468` / `order-service` `V1_7`):** `backend/services/order-service/src/main/resources/db/migration/V1_7__change_orders_and_delivery_audit.sql:25-70` and `backend/services/order-service/src/main/java/com/opencrm/order/audit/DeliveryAuditService.java:33-145` persist append-only `DELIVERED` and `ORDER_FULFILLED` entries (`backend/services/order-service/src/main/java/com/opencrm/order/audit/DeliveryMilestone.java:4-13`). Note: **no `DeliveryRecorded` Kafka event contract exists yet** in `EventContractRegistry.java`; BC-10 consumption requires an owner-gated outbox event contract.
   - **Contract / Subscription Activation (`contract-asset-management`):** `SUBSCRIPTION_ACTIVATED_V1` is `PUBLISHED` (`backend/libs/common/src/main/java/com/opencrm/common/event/EventContractRegistry.java:288`), while `CONTRACT_EXECUTED_V1` remains `RESERVED` (`backend/libs/common/src/main/java/com/opencrm/common/event/EventContractRegistry.java:306`); there is **no `ContractActivated` contract** in `EventContractRegistry.java`.
   - **Q2R Saga Pivot Hook (`order-service`):** `backend/services/order-service/src/main/java/com/opencrm/order/saga/model/Q2rSagaStep.java:10,19` and `backend/services/order-service/src/main/java/com/opencrm/order/saga/model/Q2rSagaDefinition.java:17` already define `CREATE_BILLING_SCHEDULE` as the **ADR-027 `PIVOT` step** (`backend/services/order-service/src/main/java/com/opencrm/order/saga/engine/QuoteToRevenueSagaEngine.java:545-547` refuses manual compensation once completed), while `backend/services/order-service/src/main/java/com/opencrm/order/saga/port/OutboxSagaCommandPort.java:26` defers dispatch until the ADR-026 command contract is ratified.

---

## 3. Service Placement Options (`ADR-008` Analysis)

| Option | Description | Pros | Cons / Governance Impact |
| --- | --- | --- | --- |
| **Option A (Recommended) — Dedicated `billing-service` + `billing` Schema** | Stand up a new Spring Boot service `backend/services/billing-service` owning the `billing` PostgreSQL schema, Flyway history, ACL ports (ERP, tax, payment), and Q2R `CREATE_BILLING_SCHEDULE` command consumer. | Clean `ADR-008` bounded-context isolation; independent PCI/financial audit boundary; prevents `contract-asset-management` from becoming a monolith; aligns with `Q2rSagaStep.CREATE_BILLING_SCHEDULE` (`backend/services/order-service/src/main/java/com/opencrm/order/saga/model/Q2rSagaStep.java:19`). | Requires a new `ADR` / `ADR-008` amendment (`docs/adr/ADR-008-postgres-schema-per-service.md:6`), new Maven module, gateway routes, Entra workload identity entry, and CI wiring. |
| **Option B — Interim `billing` Package Inside `contract-asset-management`** | Host billing-schedule/ACL tables inside the `contract` schema (`contract-asset-management`) behind strict package & port boundaries for later extraction. | Zero new deployable or schema in Wave 1; immediate access to `UsageRated` / `Subscription` context without cross-service latency. | Couples financial invoicing, tax, and payment ledger lifecycle to contract/subscription persistence; violates clean BC-07/BC-09 vs BC-10 separation; harder future PCI/SOX extraction. |

---

## 4. Target Event Contracts & Financial Invariants (`BC-10-01`..`BC-10-04`)

### 4.1 Candidate Domain Events (All Unregistered Today — Require `ADR-018` / `ADR-026` Ratification)
- **`BillingScheduleCreated` (`BC-10-01` / `DRG-473`):** Emitted on Q2R `CREATE_BILLING_SCHEDULE` completion (and reply to `order-service` saga). Carries `billingScheduleId`, `tenantId`, `contractId`/`orderId`, `currency`, `billingFrequency`, `lines[]`, and `idempotencyKey`.
- **`InvoiceGenerated` (`BC-10-02` / `DRG-474`):** Emitted when scheduled recurring charges, `UsageRated` period lines (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/persistence/OutboxUsageRatedEventPublisher.java:19-31`), or milestone `DeliveryRecorded` charges finalize into an immutable invoice document.
- **`TaxDetermined` (`BC-10-03` / `DRG-475`):** Emitted by the tax ACL port recording jurisdiction breakdown, tax engine provider reference, nexus basis, and deterministic tax calculation digest.
- **`PaymentRecorded` (`BC-10-04` / `DRG-476`):** Emitted when an external payment/ERP settlement or credit memo posts against an invoice, updating open balance idempotently.

### 4.2 Mandatory Invariants (Non-Negotiable Regardless of Option A vs Option B)
1. **Strict Idempotency (`ADR-018`):** Every inbound command (`CREATE_BILLING_SCHEDULE`) and event (`UsageRated`, `DeliveryRecorded`, `SubscriptionActivated`/`ContractExecuted`) MUST be claimed via `KafkaInbox` plus DB unique key (`(tenant_id, source_type, source_id, billing_period)`). Duplicate delivery NEVER double-bills or issues duplicate invoices.
2. **Single-Currency Isolation & Deterministic Rounding:** Every billing schedule, invoice, tax line, and payment MUST carry an explicit ISO-4217 currency code; **mixed currencies are never summed 1:1**. Monetary arithmetic uses `BigDecimal` with explicit minor-unit scale and `RoundingMode.HALF_UP` (zero `double`/`float`).
3. **Immutable Posted Invoices & Credit Memos:** Posted invoices are append-only; corrections occur strictly via linked credit/debit memos with BC-20 hash-chained audit entries and verified non-generic actors (zero `"system"` actor fallback).
4. **ADR-027 Pivot Discipline:** Because `CREATE_BILLING_SCHEDULE` is the Q2R saga `PIVOT` step (`backend/services/order-service/src/main/java/com/opencrm/order/saga/model/Q2rSagaStep.java:19`), any failure after schedule commit MUST park in `NEEDS_ATTENTION` / forward-recovery rather than silently deleting posted billing state.
5. **ACL Isolation:** External ERP, tax, and payment-gateway calls live exclusively behind typed ACL port interfaces with circuit breakers/rate limits (replacing the simulated `Thread.sleep(500)` in `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/acl/ErpAdapter.java:34`) and NEVER execute inside a Kafka listener database transaction (`ADR-018 D6`).

---

## 5. `NEEDS_OWNER (drg only)` Decision Table

All decisions below are **strictly unresolved** on `27d972cc`. No BC-10 code, Flyway migration, or event contract may be implemented before `drg` records explicit rulings.

| # | Decision Topic | Unresolved Question for `drg` | Candidate Options (Informational Only — NOT Chosen) | Blocks |
| --- | --- | --- | --- | --- |
| **1** | **Service & Schema Placement (`ADR-008`)** | Adopt **Option A** (new `billing-service` + `billing` schema via new ADR) or **Option B** (interim package in `contract-asset-management`)? | Option A (Recommended) vs Option B. | `DRG-473`..`DRG-476` scaffolding, Flyway schema, gateway routes, Entra manifest. |
| **2** | **ERP, Tax & Payment Vendor ACL Targets** | Which concrete external providers (or stub-first ACL contracts) govern `ErpBillingPort`, `TaxEnginePort` (e.g., Avalara / Vertex / Stripe Tax / native), and `PaymentGatewayPort`? | Provider-agnostic ACL ports + deterministic mock/sandbox adapter first vs direct vendor SDK integration. | `DRG-473`, `DRG-475`, `DRG-476` adapter design & secrets/Key Vault configuration. |
| **3** | **Upstream Event Contracts (`DeliveryRecorded` & `ContractActivated`)** | Promote `CONTRACT_EXECUTED_V1` (`backend/libs/common/src/main/java/com/opencrm/common/event/EventContractRegistry.java:306`) or add `ContractActivated`, and introduce an outbox `DeliveryRecorded` event from `order-service` `V1_7`? | Reuse `CONTRACT_EXECUTED_V1` + add `DeliveryRecorded` v1 vs trigger exclusively from Q2R `CREATE_BILLING_SCHEDULE` command. | `EventContractRegistry.java`, `order-service` outbox, `CAM` activation emitter. |
| **4** | **Dunning, Credit-Memo & Tax-Rounding Policy** | What are the dunning retry/escalation cadence, credit-memo approval threshold, and invoice-level vs line-level tax rounding rules? | Line-level `HALF_UP` vs invoice-level rounding; automated credit memo under threshold vs DealDesk/CFO approval. | `DRG-474`, `DRG-475`, `DRG-476` domain rules & financial audit compliance. |

---

## 6. Honest Disclosures

- **Zero code, schema, config, or ADR changes** were made in this brief.
- **Notion MCP unavailable (`HTTP 401`):** Grounded strictly in committed files at `27d972cc`.
- **GitNexus (`GITNEXUS_ABSENT` in `w03`):** Every `path:line` citation was verified programmatically against `git show 27d972cc:<path>` (`0` errors).
