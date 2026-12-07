# DRG-290 (EPIC: BC-08 Order Orchestration) — Status, ADR-024..027 Compliance & Sequencing Verification Report

- **Run ID:** `20261207-123040` (Wave 05, Task `W05.2`, Worker `w02`)
- **Verified Base SHA:** `41f6eb7e4a6961bcdb29925c63f8f0905bf8d9e0` (`factory/20261207-123040/integration`, post-Wave 04 merge)
- **Verification Date:** `2026-12-07`
- **Mode:** Strictly read-only ADR/brief/codebase verification + canonical Markdown report (zero edits to `backend/**`, `frontend/**`, `docs/adr/**`, or existing `docs/plans/**`)
- **Governance Frame:** Accepted ADRs `ADR-024`, `ADR-025`, `ADR-026`, `ADR-027` (plus anchor ADRs `ADR-008`, `ADR-017`, `ADR-018`), Accepted briefs `drg-505`, `drg-464`, `drg-465`, `drg-506-507`, `adr-reconcile-adr-024-027.md`, and factory rulings `DEC-001`, `DEC-002`, `DEC-008`.
- **GitNexus Disclosure:** `.gitnexus/` is absent in isolated worktree `/home/nimo/worktrees/factory-live/open-crm-cpq/20261207-123040/w02`; no production code symbol was modified. All file, symbol, migration, contract, and hold claims below were verified directly against `41f6eb7e4a6961bcdb29925c63f8f0905bf8d9e0` via source reads, `rg`, and programmatic line-bound validation.

> **Base-SHA Honesty Guardrail (`41f6eb7e`):** This report strictly separates (a) code and tests **LANDED & VERIFIED on `41f6eb7e`** (`DRG-994`, `DRG-505`, prerequisite `DRG-314`), (b) work **IN-FLIGHT in Wave 05 `W05.1` (`DRG-464`)** governed by `DEC-008` and Accepted `drg-464-submit-order-decision-brief.md` (with zero fabricated unmerged `V1_3` or handler `file:line` citations or unexecuted test counts), and (c) downstream child stories **STRICTLY SEQUENCED NEXT** (`DRG-465 -> DRG-466 -> (DRG-467, DRG-468)` and parallel `DRG-506 -> DRG-507`).

---

## 1. Executive Status Summary (`41f6eb7e`)

| Story / Artifact | BC / Role | Status at `41f6eb7e` | Verified Evidence on `41f6eb7e` / Authoritative Gate |
|---|---|---|---|
| **DRG-994** | `order-service` scaffold | **LANDED & VERIFIED** | `backend/pom.xml:39`; `backend/services/order-service/src/main/resources/application.yml:1-62` (`server.port: 8092`, `ddl-auto: validate`, schema `orders`); `V1_1__create_orders_schema.sql:1-14` + `V1_1__drop_orders_schema.sql:1-10`; `OrderServiceScaffoldIntegrationTest.java:99-103` (zero `@RestController`s); `SecurityBaselineTest.java:12-18`. |
| **DRG-505** | `SAGA-01` Quote-to-Revenue process manager | **LANDED & VERIFIED** | `V1_2__create_saga_tables.sql:1-133` + `V1_2__drop_saga_tables.sql:1-11`; `QuoteToRevenueSagaEngine.java:46-1067`; `SagaDeadlineSweeper.java:19-60`; `ScheduledSagaDeadlineSweeper.java:11-29`; `QuoteAcceptedSagaListener.java:23-66`; `JdbcSagaRepository.java:31-445` (`FOR UPDATE SKIP LOCKED`, optimistic locking); `Q2rSagaStep.java:16-58`; `Q2rSagaDefinition.java:10-130`; `SagaProperties.java:21-117` (ADR-027 D-03 jitter); Wave 02 verified **35 unit + 56 PostgreSQL 16 ITs PASS** (including cross-tenant duplicate/repair hardening and jitter tests). |
| **DRG-314** | `BC-18-01` `ModelVersion` (prereq for `DRG-465`) | **LANDED & VERIFIED** | `backend/services/product-service/src/main/java/com/opencrm/product/modelversion/ModelVersion.java:20-55`; `ModelVersionService.java:39-300`; `ModelVersionController.java:23-62`; `CatalogModelVersionRecorder.java:41-148`; `V1_15__model_versions.sql:1-126` (insert-only DB triggers); `ModelVersionCreatedEvent.java:20-36`; `EventContractRegistry.java:162-164` (`PUBLISHED`). |
| **DRG-464** | `BC-08-01` Submit order | **IN-FLIGHT IN WAVE 05 (`W05.1` / `w01`)** | **Not yet merged on `41f6eb7e`** (confirmed zero `V1_3__*`, zero `Order` entity/handler, zero `Kind.COMMAND`, zero `ORDER_*` contracts in `libs/common`). Governed by Accepted `docs/plans/drg-464-submit-order-decision-brief.md:8-13,44-66` (§3 replacement ACs + Q2(b) saga handler) and `DEC-008` (`G-464.1`–`G-464.4`). |
| **DRG-465** | `BC-08-02` Decomposition rules | **STRICTLY SEQUENCED NEXT** (unblocks immediately upon `DRG-464` merge) | Accepted brief `docs/plans/drg-465-decomposition-rules-decision-brief.md:3-8,30-42,56-60` (Q1 `ON_HOLD`/`UNMAPPED_PRODUCT`, Q2 wait for BC-18 / no interim local version, Q3 gate `DRG-994 + DRG-505 + DRG-464 + DRG-314`). Three of four prerequisites (`DRG-994`, `DRG-505`, `DRG-314`) are already landed on `41f6eb7e`. |
| **DRG-466** | `BC-08-03` Fulfillment orchestrator | **SEQUENCED AFTER `DRG-465`** | Governed by `ADR-024` D-02/D-05, `ADR-025` D-02 (per-line fulfillment saga on `OrderDecomposed`), `ADR-026`, `ADR-027` D-02 (per-line PNR on dispatch). Owns `ActivateSubscription` command & `opencrm.contract.subscription-source` strangler switch. No implementation code or event contracts on `41f6eb7e`. |
| **DRG-467** | `BC-08-04` Change orders & PNR cancellation | **SEQUENCED AFTER `DRG-466`** | Governed by `ADR-024` D-07 (post-PNR change order as new `Order` with `ADD`/`MODIFY`/`RENEW`/`CANCEL`/`SUSPEND`/`RESUME` vs pre-PNR in-flight revision; splits BC-08-04 into two stories) and `ADR-027` D-02. No code on `41f6eb7e`. |
| **DRG-468** | `BC-08-05` Delivery audit & `OrderFulfilled` | **SEQUENCED AFTER `DRG-466`** | Governed by `ADR-024` D-02/D-05 (`OrderFulfilled` on terminal header `FULFILLED` with ≥1 `DELIVERED` line) and `ADR-025` D-02 (`DeliveryRecorded` → `CreateBillingSchedule` → `IdentifyObligations`). No dedicated brief or code on `41f6eb7e`. |
| **DRG-506** | `SAGA-02` Compensation test harness | **PARALLEL FOLLOW-UP AFTER `DRG-505`** | Accepted brief `docs/plans/drg-506-507-saga-harness-observability-decision-brief.md:35-51,134-153` (§8 scenarios). `Q2rSagaFaultInjectionIntegrationTest.java:67-579` already delivers DRG-505's PostgreSQL 16 fault-injection seam; DRG-506 generalises the harness across future sagas/steps without breaking `ON_HOLD` (`:92-93`). |
| **DRG-507** | `SAGA-03` Stuck-saga alerts & ops API | **SEQUENCED AFTER `DRG-506`** | Accepted brief `docs/plans/drg-506-507-saga-harness-observability-decision-brief.md:84-90,118-132,163-167` (Micrometer `MeterBinder`, 24h parked alert, `/api/v1/**` `Admin` manual resume/compensate writing `saga_step_log` + `AuditTrailService` in one TX; UI screen separate; infra dashboards/alerts are G02). |
| **DRG-578** | Amendment on-prem decomposition/fulfilment | **PROPOSAL ONLY (NO-GO)** | `docs/renewals-amendments/prereq/story-drg-578-fulfilment-decompose-decision-brief.md:3-7,19,52,107-243,287-304` (`OQ1..OQ11` blank owner slots; product/impl brief NO-GO; distinct from standard-terms quote path in `order-service`). |

### Authorized Execution DAG (Verified Across Accepted Briefs & `DEC-008`)

```text
[LANDED on 41f6eb7e]  DRG-994 (order-service scaffold, V1_1, port 8092)
                           │
[LANDED on 41f6eb7e]  DRG-505 (SAGA-01 Q2R engine, V1_2, ADR-027 step classes & jitter)
                           │
            ┌──────────────┴───────────────────────────────┐
            ▼                                              ▼
[IN-FLIGHT W05.1] DRG-464 (BC-08-01 SubmitOrder,     [NEXT PARALLEL] DRG-506 (SAGA-02 harness)
                  V1_3, ADR-026 Kind.COMMAND)                       │
            │   ▲                                                   ▼
            │   └──── [LANDED on 41f6eb7e] DRG-314   [NEXT PARALLEL] DRG-507 (SAGA-03 metrics
            │         (BC-18-01 ModelVersion)                         & Admin ops API)
            ▼
[NEXT]      DRG-465 (BC-08-02 DecompositionRules, OrderDecomposed, UNMAPPED_PRODUCT hold)
            │
            ▼
[FUTURE]    DRG-466 (BC-08-03 Fulfillment orchestrator, per-line saga, ActivateSubscription)
            │
            ├──────────────────────────────┐
            ▼                              ▼
[FUTURE]    DRG-467 (BC-08-04 Change      DRG-468 (BC-08-05 Delivery audit & OrderFulfilled)
            orders & PNR cancellation)
```

*Source anchor:* `docs/plans/drg-506-507-saga-harness-observability-decision-brief.md:50` (`DRG-994 -> DRG-505 -> (DRG-464 -> DRG-465) || (DRG-506 -> DRG-507)`), `docs/plans/drg-465-decomposition-rules-decision-brief.md:8,40-42` (`DRG-314` gate), and `DEC-008` (`DRG-464 -> DRG-465 -> DRG-466 -> (DRG-467, DRG-468)`).

---

## 2. ADR-024 / ADR-025 / ADR-026 / ADR-027 Compliance Matrix (at `41f6eb7e`)

### 2.1 `ADR-024` — Order Orchestration Context (`docs/adr/ADR-024-order-orchestration-context.md`, Accepted 2026-10-17)

| Decision / Fitness Rule | ADR Anchor | Status on `41f6eb7e` | Verified Codebase Evidence (`41f6eb7e`) / Sequencing Target |
|---|---|---|---|
| **D-01** Dedicated `order-service`, PostgreSQL schema `orders`, owns `Order`, `OrderLine`, `DecompositionRule`, `FulfillmentRequest`, saga tables | `docs/adr/ADR-024-order-orchestration-context.md:29-36` | **PARTIAL — Scaffold & Saga LANDED; Order tables IN-FLIGHT (`W05.1`)** | `order-service` module in `backend/pom.xml:39`; `V1_1__create_orders_schema.sql:12-14` & `V1_2__create_saga_tables.sql:11-133`; `application.yml:3,5,10,14,19-20`. **Port note:** `ADR-024:31` mentions `8091`, whereas landed DRG-994/DRG-505 uses `server.port: 8092` (`application.yml:22-23`, `ApplicationConfigurationTest.java:36`), explicitly affirmed by `DEC-002 OD-03d` (doc-only drift). `orders` & `order_lines` targeted by `W05.1` (`DRG-464`); `DecompositionRule` by `DRG-465`; `FulfillmentRequest` by `DRG-466`. |
| **D-02** Subscription activation moves to `ActivateSubscription` command behind strangler switch `opencrm.contract.subscription-source` (`quote-accepted` default); `OrderFulfilled` on header `FULFILLED` | `docs/adr/ADR-024-order-orchestration-context.md:38-49` | **HOLD PRESERVED (FUTURE `DRG-466` / `DRG-468`)** | Zero `opencrm.contract.subscription-source` references in `backend/`; CAM continues consuming `QuoteAccepted` directly (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/event/QuoteAcceptedEventConsumer.java:67-77`). Out of scope for `DRG-464` (`docs/plans/drg-464-submit-order-decision-brief.md:61`). |
| **D-03** Dual order sources & idempotency keys: `(QUOTE, quote UUID)` for standard-terms quote; `(CONTRACT, contract id, amendment number)` reserved for BC-07 | `docs/adr/ADR-024-order-orchestration-context.md:51-60` | **SAGA LANDED (`DRG-505`); ORDER TABLE IN-FLIGHT (`W05.1`)** | Q2R saga keys 1 saga per `quoteId` (`V1_2__create_saga_tables.sql:35`, `QuoteToRevenueSagaEngine.java:104-116,188-213`). `orders.orders` unique key on `(tenant_id, source_type, source_id, source_amendment_no)` is targeted by `W05.1` (`DEC-008 G-464.1`, `drg-464-submit-order-decision-brief.md:52-53`). |
| **D-04** Event-only input from `QuoteAccepted.lineItems` (zero sync edges per `ADR-017:43`); `null lineItems` -> `ON_HOLD` (`MISSING_SOURCE_DATA`), never fulfilled empty; repair re-emit resumes | `docs/adr/ADR-024-order-orchestration-context.md:62-71` | **SAGA LANDED (`DRG-505`); ORDER HANDLER IN-FLIGHT (`W05.1`)** | `QuoteAcceptedEvent.java:27-32,65,215-242` carries nullable `lineItems`. `QuoteToRevenueSagaEngine.java:109-113,126-159,865-929` places `null lineItems` in `ON_HOLD (MISSING_SOURCE_DATA)` and resumes on same-tenant repair (cross-tenant repair blocked at `:106,982-986`, tested in `QuoteToRevenueSagaEngineTest.java:171-190,409-449` and `Q2rSagaFaultInjectionIntegrationTest.java:533-578`). Zero outbound HTTP clients in `order-service`. Order-level hold targeted by `W05.1`. |
| **D-05** Header & line state machines (`SUBMITTED`..`CANCELLED`, `PENDING`..`CANCELLED`), closed hold reasons, per-line fulfillment saga, per-line PNR | `docs/adr/ADR-024-order-orchestration-context.md:73-84` | **HOLD REASONS LANDED (`DRG-505`); ORDER STATES IN-FLIGHT (`W05.1`) / FUTURE (`DRG-465..468`)** | `SagaHoldReason` & `SagaState` landed in `order-service`; `Order`/`OrderLine` states targeted by `W05.1` (`DRG-464`), `DECOMPOSED`/`UNMAPPED_PRODUCT` by `DRG-465`, fulfillment states & PNR by `DRG-466..468`. |
| **D-06** UUID `orderId`; `SubmitOrder` idempotent on D-03 source key | `docs/adr/ADR-024-order-orchestration-context.md:86-88` | **IN-FLIGHT (`W05.1` / `DRG-464`)** | Targeted by `W05.1` (`DEC-008 G-464.1`, `drg-464-submit-order-decision-brief.md:52-53`). |
| **D-07** Change orders after PNR are new `Order`s (`ADD`/`MODIFY`/`RENEW`/`CANCEL`/`SUSPEND`/`RESUME`); pre-PNR in-flight revision; splits BC-08-04 | `docs/adr/ADR-024-order-orchestration-context.md:90-92` | **FUTURE (`DRG-467`)** | Explicitly sequenced after `DRG-466` per `DEC-008`. |
| **Fitness 1** `EventContractRegistry` lists order events (`owner=order-service`) & commands (`producer=order-service`) enforced by `EventContractFitnessTest` | `docs/adr/ADR-024-order-orchestration-context.md:111` | **IN-FLIGHT (`W05.1` / `DRG-464`)** | `EventContractRegistry.java:82-534` currently has 64 contracts (0 `ORDER_*`); `W05.1` registers all 6 order contracts & extends `EventContractFitnessTest`. |
| **Fitness 2** No `Order*` type outside `order-service` and `backend/libs/common/.../event/dto` | `docs/adr/ADR-024-order-orchestration-context.md:112` | **VERIFIED CLEAN ON `41f6eb7e` (TEST IN-FLIGHT `W05.1`)** | Live scan of `backend/services/*/src/main/java` finds only `OrderServiceApplication.java:18` (inside `order-service`) and `OrderedAssetHistoryReplay.java:26` in CAM (asset replay helper — does not match `^Order($|[A-Z])` per `DEC-008 G-464.4`). Fitness test targeted by `W05.1`. |
| **Fitness 3** CAM test asserts exactly one subscription source active per config | `docs/adr/ADR-024-order-orchestration-context.md:113` | **FUTURE (`DRG-466`)** | Activates when `DRG-466` introduces `opencrm.contract.subscription-source`. |

### 2.2 `ADR-025` — Saga Process Manager (`docs/adr/ADR-025-saga-process-manager.md`, Accepted 2026-10-17)

| Decision / Fitness Rule | ADR Anchor | Status on `41f6eb7e` | Verified Codebase Evidence (`41f6eb7e`) / Sequencing Target |
|---|---|---|---|
| **D-01** Orchestration over choreography | `docs/adr/ADR-025-saga-process-manager.md:33-35` | **LANDED (`DRG-505`)** | `QuoteToRevenueSagaEngine.java:46-1067` owns step ordering, deadlines, retries, holds, and compensation. |
| **D-02** Two process managers hosted in `order-service`: Q2R (1/accepted quote) and Fulfillment (1/order line) | `docs/adr/ADR-025-saga-process-manager.md:37-47` | **Q2R LANDED (`DRG-505`); FULFILLMENT FUTURE (`DRG-466`)** | Q2R step model landed (`Q2rSagaDefinition.java:12-20`, `Q2rSagaStep.java:16-20`, `DEC-002 OD-02`: `CREATE_CONTRACT` conditional → `SUBMIT_ORDER` → `CREATE_BILLING_SCHEDULE` → `IDENTIFY_OBLIGATIONS`). Per-line Fulfillment saga sequenced to `DRG-466`. |
| **D-03** Persisted PostgreSQL `saga_instance` + append-only `saga_step_log`; single-TX state + log + command; `KafkaInbox.claimKey`; stale-reply check; optimistic lock | `docs/adr/ADR-025-saga-process-manager.md:49-57` | **LANDED (`DRG-505`)** | `V1_2__create_saga_tables.sql:11-98`; `JdbcSagaRepository.java:64-67,110-172,274-304`; `QuoteToRevenueSagaEngine.java:92-102,221-268,931-964`; `KafkaInbox.java:54-63`; verified by `QuoteToRevenueSagaEngineTest.java:194-243,366-379` and `Q2rSagaFaultInjectionIntegrationTest.java:192-263,443-481`. |
| **D-04** Correlation = quote UUID; `EventCorrelation` scope on Kafka & sweeper triggers | `docs/adr/ADR-025-saga-process-manager.md:59-65` | **LANDED (`DRG-505`)** | `EventCorrelation.java:26-79`; `QuoteToRevenueSagaEngine.java:191,378,394,502,631,905`; asserted across all commands including sweeper triggers in `Q2rSagaFaultInjectionIntegrationTest.java:304-306`. |
| **D-05** Per-step deadlines swept via `FOR UPDATE SKIP LOCKED`; Micrometer lag/age/parked metrics & alerts | `docs/adr/ADR-025-saga-process-manager.md:67-69` | **SWEEPER LANDED (`DRG-505`); METRICS FUTURE (`DRG-507`)** | `JdbcSagaRepository.java:253-271` (`FOR UPDATE SKIP LOCKED`), `SagaDeadlineSweeper.java:44-59`, `ScheduledSagaDeadlineSweeper.java:11-29`, verified under concurrency in `Q2rSagaFaultInjectionIntegrationTest.java:452-481`. Micrometer `MeterBinder` & 24h parked alert belong to `DRG-507` (`drg-506-507-saga-harness-observability-decision-brief.md:121-124,165`). |
| **D-06** Temporal deferred | `docs/adr/ADR-025-saga-process-manager.md:71-78` | **HONORED** | Zero Temporal dependencies in `backend/services/order-service`. |
| **D-07 (Hold)** No saga runs in an env until outbox relay runs & backlog is triaged | `docs/adr/ADR-025-saga-process-manager.md:80-82` | **HOLD INTACT** | `OutboxProperties.java:25` (`Relay.enabled = false`); `application.yml:38` (`opencrm.saga.enabled: ${OPENCRM_SAGA_ENABLED:false}`); `ApplicationConfigurationTest.java:50-52`; `SagaFeatureFlagGatingTest.java:39-46`; `OrderServiceScaffoldIntegrationTest.java:106-109`. |
| **Fitness 1** Every step declares ADR-027 class | `docs/adr/ADR-025-saga-process-manager.md:102` | **LANDED (`DRG-505`)** | `SagaArchitectureFitnessTest.java:77-119` (`q2rStepsSatisfyAdr027Invariants`, `validatorRejectsInvalidStepDefinitions`). |
| **Fitness 2** Fault-injection test per step | `docs/adr/ADR-025-saga-process-manager.md:103` | **Q2R LANDED (`DRG-505`); GENERALISED HARNESS FUTURE (`DRG-506`)** | Parameterised `@EnumSource(Q2rSagaStep.class)` timeout tests in `QuoteToRevenueSagaEngineTest.java:248-307` and `Q2rSagaFaultInjectionIntegrationTest.java:268-338`. |
| **Fitness 3** `saga_instance` / `saga_step_log` appear only in `orders` schema | `docs/adr/ADR-025-saga-process-manager.md:104` | **LANDED (`DRG-505`)** | `SagaArchitectureFitnessTest.java:35-73` (`sagaTablesAppearOnlyInOrderServiceMigrations`). |

### 2.3 `ADR-026` — Command Messages (`docs/adr/ADR-026-command-messages.md`, Accepted 2026-10-17)

| Decision / Fitness Rule | ADR Anchor | Status on `41f6eb7e` | Verified Codebase Evidence (`41f6eb7e`) / Sequencing Target |
|---|---|---|---|
| **D-01** `cpq.<target>.command.<verb>` + 2 target-owned reply topics (success + rejection) | `docs/adr/ADR-026-command-messages.md:25-29` | **IN-FLIGHT (`W05.1` / `DRG-464`)** | Deferred from `DRG-505` per Accepted `drg-505-saga-01-q2r-process-manager-decision-brief.md:14,79,86` (`LoggingSagaCommandPort.java:8-11`). On `41f6eb7e`, `KafkaTopics.java:12-170` has 64 constants and 0 `*.command.*` topics. `W05.1` adds `SubmitOrder` / `CancelOrder` commands + 4 reply topics. |
| **D-02** `EventContract` gains `kind` (`EVENT`/`COMMAND`) & `producer`; mirror fitness (1 listener in owner, 1 publisher in producer) | `docs/adr/ADR-026-command-messages.md:31-37` | **IN-FLIGHT (`W05.1` / `DRG-464`)** | On `41f6eb7e`, `EventContractRegistry.java:101-120` still has the 6-field `EVENT`-only `EventContract` record. `W05.1` extends `EventContractRegistry`, `EventContractRegistryTest`, and `EventContractFitnessTest` (`DEC-008 G-464.2`). |
| **D-03** ADR-018 D4 headers + payload envelope (`commandId`, `sagaId`, `stepId`, `attempt`, `deadline`); `KafkaInbox.claimKey(<type>, <commandId>)` + business key | `docs/adr/ADR-026-command-messages.md:39-44` | **SAGA PORT LANDED (`DRG-505`); WIRE COMMANDS IN-FLIGHT (`W05.1`)** | `SagaCommand` & `SagaStepReply` carry `commandId`, `sagaId`, `step`, `attempt`, `deadlineAt` inside `order-service`; Kafka command/reply DTOs & handlers targeted by `W05.1`. |
| **D-04** Record key = `order line id` for line commands, subject id for order/quote commands | `docs/adr/ADR-026-command-messages.md:46-50` | **IN-FLIGHT (`W05.1`) / FUTURE (`DRG-466`)** | `W05.1` keys order-level commands by `quoteId` / `correlationId`; per-line keying applies in `DRG-466`. |
| **D-05** HTTP for reads only, never saga commands | `docs/adr/ADR-026-command-messages.md:52-54` | **HONORED** | Zero HTTP command endpoints or outbound HTTP clients in `order-service` (`OrderServiceScaffoldIntegrationTest.java:99-103`). |
| **Fitness 1–3** `EventContractFitnessTest` mirror check, command topic regex, paired reply check | `docs/adr/ADR-026-command-messages.md:71-73` | **IN-FLIGHT (`W05.1` / `DRG-464`)** | Targeted directly by `W05.1` (`DEC-008 G-464.2`). |

### 2.4 `ADR-027` — Compensation & Point of No Return (`docs/adr/ADR-027-compensation-and-point-of-no-return.md`, Accepted 2026-10-17)

| Decision / Fitness Rule | ADR Anchor | Status on `41f6eb7e` | Verified Codebase Evidence (`41f6eb7e`) / Sequencing Target |
|---|---|---|---|
| **D-01** `COMPENSATABLE` / `PIVOT` / `RETRIABLE` classes; reverse-order compensation including timed-out step; idempotent no-op if never applied | `docs/adr/ADR-027-compensation-and-point-of-no-return.md:27-37` | **LANDED (`DRG-505`)** | `StepClass.java:6-13`; `Q2rSagaStep.java:16-20`; `Q2rSagaDefinition.java:45-87`; `QuoteToRevenueSagaEngine.java:626-815`; verified in `QuoteToRevenueSagaEngineTest.java:248-307` and `Q2rSagaFaultInjectionIntegrationTest.java:268-392` (including restart mid-compensation & no-op count assertions). |
| **D-02** Per-line PNR crossed on dispatch of first non-compensatable fulfillment request | `docs/adr/ADR-027-compensation-and-point-of-no-return.md:39-48` | **FUTURE (`DRG-466` / `DRG-467`)** | Applies to fulfillment line dispatch (`DRG-466`) and change orders (`DRG-467`). |
| **D-03** Bounded exponential backoff with jitter + configurable per-step deadlines | `docs/adr/ADR-027-compensation-and-point-of-no-return.md:50-52` | **LANDED (`DRG-505` + Wave 02 `W02.2`)** | `SagaProperties.java:49,63-116` (`backoffJitterFactor`, `backoffForAttempt(int, DoubleSupplier)`, per-step `stepDeadlines`); `application.yml:40-52`; verified by `SagaPropertiesTest.java:16-100` & `ApplicationConfigurationTest.java:50-56`. |
| **D-04** Park in `NEEDS_ATTENTION` past pivot / failed compensation (no auto-rollback); `/api/v1/**` `Admin` ops API writing `user:<oid>` + reason to `saga_step_log` & BC-20 | `docs/adr/ADR-027-compensation-and-point-of-no-return.md:54-60` | **PARKING LANDED (`DRG-505`); OPS API FUTURE (`DRG-507`)** | `QuoteToRevenueSagaEngine.java:748-752,810-863` (`parkSaga`); verified in `QuoteToRevenueSagaEngineTest.java:301-331` and `Q2rSagaFaultInjectionIntegrationTest.java:333-337,396-416`. `Admin` ops API + `AuditTrailService` dual write belong to `DRG-507` (`drg-506-507-saga-harness-observability-decision-brief.md:126-127,163,165`); `order-service` stays controller-free until `DRG-507`. |
| **D-05** Compensations are ADR-026 commands, idempotent & retried; failed compensation parks, never dropped | `docs/adr/ADR-027-compensation-and-point-of-no-return.md:62-64` | **SAGA ENGINE LANDED (`DRG-505`); `CancelOrder` COMMAND IN-FLIGHT (`W05.1`)** | Engine compensation retry & park verified in `QuoteToRevenueSagaEngine.java:443-491,705-752` & `Q2rSagaFaultInjectionIntegrationTest.java:396-416`; `CancelOrderCommandHandler` wired in `W05.1`. |
| **D-06** `ON_HOLD` pauses without consuming retries, advancing deadlines, or compensating | `docs/adr/ADR-027-compensation-and-point-of-no-return.md:66-68` | **LANDED (`DRG-505`)** | `QuoteToRevenueSagaEngine.java:233-237,273-384`; verified in `QuoteToRevenueSagaEngineTest.java:335-362` & `Q2rSagaFaultInjectionIntegrationTest.java:420-439`. |
| **D-07** Exit criteria: every compensatable step undone, every pivot/retriable parked, no saga ends outside `{COMPLETED, COMPENSATED, NEEDS_ATTENTION}` | `docs/adr/ADR-027-compensation-and-point-of-no-return.md:70-76` | **Q2R LANDED (`DRG-505`); EXTENDED IN `DRG-506`** | Proven for all 4 Q2R steps in `Q2rSagaFaultInjectionIntegrationTest.java:268-338,342-416`. |
| **Fitness 1–3** Step-class validation, SAGA-02 fault-injection, manual-action audit test | `docs/adr/ADR-027-compensation-and-point-of-no-return.md:93-95` | **FITNESS 1–2 LANDED (`DRG-505`); FITNESS 3 FUTURE (`DRG-507`)** | Fitness 1 in `SagaArchitectureFitnessTest.java:77-119`; Fitness 2 in `Q2rSagaFaultInjectionIntegrationTest.java:268-338`; Fitness 3 activates with `DRG-507`'s manual ops API. |

### 2.5 Cross-Document Reconciliation Note (Amendments vs Standard-Terms Quotes)
- Accepted `docs/renewals-amendments/prereq/adr-reconcile-adr-024-027.md:26-38,50-87` (Accepted 2026-10-16, `DRG-577`) narrows **mid-term SaaS amendments** to CAM-only apply (no order/fulfilment saga) and scopes amendment orders to on-prem lines keyed by `(DOCUMENT, document_id, amendment_seq)`, while explicitly keeping the **standard-terms new-sale quote** path in `ADR-024` D-03 unchanged (`:66`).
- `docs/renewals-amendments/prereq/story-drg-578-fulfilment-decompose-decision-brief.md:3-7,19,52,287-304` (on-prem amendment decomposition/fulfilment) remains **Proposal only** (`OQ1..OQ11` blank owner slots; product NO-GO), and `docs/renewals-amendments/prereq/cluster-f-fulfilment-decision-frame.md:18,95,189,407,413` treats `DRG-466` strictly as an external dependency. Neither blocks `DRG-464` or `DRG-465` on the standard-terms quote path in `order-service`.

---

## 3. Standing Holds & Owner Gates Audit (Verified Intact on `41f6eb7e`)

| Hold / Owner Gate | Authority | Verified Location (`41f6eb7e`) | Observed Value / State | Verdict |
|---|---|---|---|---|
| `order-service` port `8092` | `DEC-002 OD-03d`, `DRG-994` | `backend/services/order-service/src/main/resources/application.yml:22-23`; `ApplicationConfigurationTest.java:36` | `server.port: 8092` | **INTACT** |
| `opencrm.saga.enabled` default `false` | G03, `drg-505:17,80`, `DEC-001 G0.2` | `backend/services/order-service/src/main/resources/application.yml:38`; `SagaProperties.java:25`; `QuoteAcceptedSagaListener.java:24`; `ScheduledSagaDeadlineSweeper.java:12` | `${OPENCRM_SAGA_ENABLED:false}` (listener & sweeper absent by default) | **INTACT** |
| `opencrm.outbox.relay.enabled` default `false` | `ADR-018 D1`, `ADR-025 D-07` | `backend/libs/common/src/main/java/com/opencrm/common/event/OutboxProperties.java:25`; `ApplicationConfigurationTest.java:52` | `false` | **INTACT** |
| `order-service` controller-free & zero G02/G06 infra/gateway wiring | `DRG-994`, `DEC-008 G-464.3`, G02/G06 | `OrderServiceScaffoldIntegrationTest.java:99-103`; 0 matches for `order-service`/`8092` in `backend/services/gateway-service/src/main/resources/application.yml`, `backend/docker-compose.yml`, `.github/workflows/`, `Jenkinsfile` | Zero `@RestController`s; zero gateway/compose/CI wiring | **INTACT** |
| `order-service` no default DB password outside `dev \| test` | `ADR-016` | `backend/services/order-service/src/main/resources/application.yml:7,54-62`; `ApplicationConfigurationTest.java:61-63` | `${DB_PASSWORD}` in default profile | **INTACT** |
| `opencrm.contract.subscription-source` stays `quote-accepted` | `ADR-024 D-02`, `drg-464:61`, `DEC-008` | 0 matches in `backend/`; CAM consumes `QuoteAccepted` directly in `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/event/QuoteAcceptedEventConsumer.java:67-77` | Direct `QuoteAccepted` path unchanged | **INTACT** |
| CAM `AssetLifecycleReadiness` & S4 / asset holds | `AGENT.md`, `DEC-005 W3.0`, `DEC-009` | `AssetLifecycleReadiness.java:11-15` (`return false;`); `AmendmentRoutingFlag.java:23,36-38` (`""` / OFF); `AssetActivation.java:20` & `EffectiveAssetActivation.java:53` (`false`); `EffectiveAssetActivationJob.java:11` (`false`) | All S4 / asset write / activation switches OFF | **INTACT** |
| `quote-service` holds (`approvals`, `jev`, `ramp`) | `ADR-005`, `ADR-014/015`, `ADR-023 D-06` | `backend/services/quote-service/src/main/resources/application.yml:94-95,107-108,116-117,120-122` | `legacy-local-read-enabled: true`, `jev.enabled: false`, `ramp.enabled: false` | **INTACT** |
| `pricing-service` holds (`acv-version`, `ramp`, `margin`) | `ADR-023 D-03/D-06` | `backend/services/pricing-service/src/main/resources/application.yml:107-119` | `acv-version: legacy`, `ramp.enabled: false`, `margin.source: placeholder` | **INTACT** |
| `crm-service` Kafka consumer holds | `ADR-018`, `DEC-005`/`DEC-006` | `backend/services/crm-service/src/main/resources/application.yml:139-141,144-146` | `quote-accepted.kafka.enabled: false`, `renewal-opportunity.kafka.enabled: false` | **INTACT** |
| Frontend proxy & zero NgRx | `ADR-007`, `AGENT.md` | `frontend/proxy.conf.json:1-26` (all 4 routes → `http://localhost:8080`); `frontend/package.json` (0 `@ngrx/` matches) | Proxy → `:8080`, zero NgRx | **INTACT** |

---

## 4. Known Gaps & Post-Wave-05 Follow-Up Checklist

1. **Wave 05 `W05.1` (`DRG-464`) Completion Gate:** Merge and verify `w01`'s `DRG-464` implementation (`libs/common` ADR-026 `Kind.COMMAND` + 6 order contracts + `order-service` `V1_3` + handlers + outbox wiring + ADR-024/026 fitness & Postgres 16 ITs) on `factory/20261207-123040/integration` before starting `DRG-465`.
2. **Next Sequenced BC-08 & SAGA Stories (in order):**
   - `DRG-465` (`BC-08-02` decomposition rules — unblocked immediately after `DRG-464`, using landed `DRG-314` `ModelVersion`).
   - Parallel track: `DRG-506` (`SAGA-02` generalised fault-injection harness) → `DRG-507` (`SAGA-03` Micrometer metrics, 24h parked alert, `Admin` manual ops API + BC-20 `AuditTrailService`).
   - Downstream BC-08: `DRG-466` (`BC-08-03` per-line fulfillment orchestrator + `ActivateSubscription` + strangler switch) → `DRG-467` (`BC-08-04` change orders & PNR cancellation) and `DRG-468` (`BC-08-05` delivery audit & `OrderFulfilled`).
3. **Owner-Only Infra / Enablement Gates (Outside Worker Scope):**
   - **G02 / G06:** `docker-compose.yml`, `Jenkinsfile`, `.github/workflows/**`, `docs/ci-contract.yaml`, and gateway wiring for `order-service` (`drg`).
   - **G03 / ADR-025 D-07:** Enable `opencrm.outbox.relay.enabled=true` and triage outbox backlog in an environment before flipping `opencrm.saga.enabled=true`.
   - **Doc-only cleanup:** Update incidental `8091` reference in `docs/adr/ADR-024-order-orchestration-context.md:31` to `8092` (or keep `DEC-002 OD-03d` as standing amendment).
   - **GitNexus:** Run `node .gitnexus/run.cjs detect-changes --scope compare --base-ref origin/main --repo .` on an indexed checkout prior to opening any PR to `main`.
