# Sprint 2 — Loop 5 Acceptance & Release-Candidate Revalidation Report

- **Run ID:** `20261207-123040`
- **Sprint / Loop:** Sprint 2 — Loop 5 (Final 8 Remaining Unworked `OPEN-CRM-CPQ` Issues, Waves 42–44)
- **Loop 5 Base Commit:** `69ed873a` (`factory/20261207-123040/integration`, cleanly rebased on `origin/main` `6eb9ec5f`)
- **Verified Wave 43/44 Merged Integration HEAD:** `ac25c18c`
- **Diff Footprint:** `76 files changed, +6,714 / -28` over `69ed873a` (`167 files changed, +17,057 / -97` cumulative Loops 4+5 over `origin/main` `6eb9ec5f`, prior to this report)
- **Decision Authority:** `DEC-036` (Sprint 2 Loop 5 8-issue plan; `ADR-024`, `ADR-025`, `ADR-026`, `ADR-027`, and `ADR-032` `Accepted`; `ADR-034` and `ADR-036` strictly `Proposed` / NOT accepted; mandatory `DEC-037` sign-off gate before Loop 5 PR push)
- **Architect Reviews:** **100% first-review `APPROVE`** across Waves 42 & 43 (`6 / 6` slices, `0` reworks — **`34` consecutive first-review `APPROVE`s across Waves 31–43**)
- **Overall Gate Status at `ac25c18c`:** **ACCEPTED FOR `DEC-037` SIGN-OFF GATE WITH EXPLICIT KNOWN GAPS** (subject to all 5 Mandatory Honest Known Gaps & Disclosures in §6, notably Docker Desktop stopped on host -> PG16 `*IntegrationTest` compiled cleanly, NOT executed locally, and UNWAIVED cumulative GitNexus `Risk level: critical`)

---

## 1. Executive Summary & 8-Issue Acceptance Matrix (`ac25c18c`)

Every `path:line` citation below is grounded directly in `ac25c18c` and programmatically verified via `git show ac25c18c:<path>` (`TOTAL ERRORS: 0`).

| # | Linear Issue | Title / Scope | Wave / Task | Verified Code & Doc Grounding (`path:line` on `ac25c18c`) | Disposition |
|---|---|---|---|---|---|
| 1 | **`DRG-466`** | `[BC-08-03]` Per-line fulfillment orchestrator with per-line PNR & reverse-order compensations (`order-service` `V1_6`) | `W42.1` | `backend/services/order-service/src/main/resources/db/migration/V1_6__fulfillment_orchestrator.sql:1-67`; non-`CASCADE` rollback `backend/services/order-service/src/main/resources/db/rollback/V1_6__drop_fulfillment_orchestrator.sql:1-15`; `backend/services/order-service/src/main/java/com/opencrm/order/fulfillment/FulfillmentStep.java:19-23` (`COMPENSATABLE` -> `PIVOT` -> `RETRIABLE`); `backend/services/order-service/src/main/java/com/opencrm/order/fulfillment/FulfillmentOrchestratorService.java:46-215`, `backend/services/order-service/src/main/java/com/opencrm/order/fulfillment/FulfillmentOrchestratorService.java:281-315` (`stampOrderLinePnr` on `DISPATCH_ACTIVATION`, reverse-order pre-PNR compensation, post-PNR `NEEDS_ATTENTION` parking); `backend/services/order-service/src/main/java/com/opencrm/order/fulfillment/JdbcFulfillmentRepository.java:1-255`; `backend/services/order-service/src/test/java/com/opencrm/order/fulfillment/FulfillmentOrchestratorServiceTest.java:1-307`; `backend/services/order-service/src/test/java/com/opencrm/order/fulfillment/FulfillmentOrchestratorIntegrationTest.java:76-125` (`.target("1.6")`) | **VERIFIED (Unit PASS; PG16 IT compiled, deferred — §6.1)** (`order-service` `73/73` unit/fitness PASS) |
| 2 | **`DRG-996`** | `quote-service` general `priceStale` flag & stale-price guard (`V1_30`) + frontend `QuoteDto.priceStale` parity | `W42.2`, `W43.2` | **`quote-service`:** `backend/services/quote-service/src/main/resources/db/migration/V1_30__quote_price_stale.sql:1-7`; non-`CASCADE` rollback `backend/services/quote-service/src/main/resources/db/rollback/V1_30__drop_quote_price_stale.sql:1-12`; `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/Quote.java:149-151`; `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/QuoteDto.java:54`; `backend/services/quote-service/src/main/java/com/opencrm/quote/ramp/RampScheduleGuard.java:29-135` (`refuseIfStale` -> `409 STALE_PRICE` on stale flat quotes, preserving ramp `RAMP_SCHEDULE_STALE`); `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/QuoteService.java:231`, `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/QuoteService.java:288`, `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/QuoteService.java:712-777`; `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalMatrixBff.java:59-61`; `backend/services/quote-service/src/test/java/com/opencrm/quote/quote/QuotePriceStaleTest.java:1-368`; `backend/services/quote-service/src/test/java/com/opencrm/quote/quote/QuotePriceStaleMigrationIntegrationTest.java:38-95` (`migrations("1.30")`); `backend/services/quote-service/src/test/java/com/opencrm/quote/lifecycle/LifecycleChangeMigrationGuardTest.java:1-108`. **`shared-models`:** `frontend/libs/shared/models/src/lib/quote.model.ts:386` (`priceStale?: boolean`); `frontend/libs/shared/models/src/lib/backend-fe-contract-parity.spec.ts:224` (`7/7` PASS) | **VERIFIED (Unit & FE Parity PASS; PG16 IT compiled, deferred — §6.1)** (`quote-service` `1,090/1,090` unit; `shared-models` `36/36` Vitest PASS) |
| 3 | **`DRG-503`** | `[BC-17-04]` Base-currency win/loss correlation & weighted pipeline forecasting (`crm-service`, `0` Flyway) | `W42.3` | `backend/services/crm-service/src/main/java/com/opencrm/crm/deal/WinLossForecastController.java:23-46` (`GET /api/v1/deals/analytics/win-loss`, `GET /api/v1/deals/analytics/forecast`); `backend/services/crm-service/src/main/java/com/opencrm/crm/deal/WinLossForecastSecurityConfiguration.java:1-31` (`@Bean OpenCrmSecurityCustomizer`, zero second `SecurityFilterChain`); `backend/services/crm-service/src/main/java/com/opencrm/crm/deal/WinLossForecastService.java:40-85`, `backend/services/crm-service/src/main/java/com/opencrm/crm/deal/WinLossForecastService.java:125-140`, `backend/services/crm-service/src/main/java/com/opencrm/crm/deal/WinLossForecastService.java:245-260`, `backend/services/crm-service/src/main/java/com/opencrm/crm/deal/WinLossForecastService.java:310-325` (`@Transactional(readOnly = true)`, `ADR-032` `isConvertedToBase` + `unconvertedDealCount`, `400 INVALID_DATE_RANGE`); `backend/services/crm-service/src/main/java/com/opencrm/crm/deal/WinLossForecastDtos.java:1-82`; `backend/services/crm-service/src/main/java/com/opencrm/crm/deal/DealRepository.java:1-101`; `backend/services/crm-service/src/test/resources/architecture/http-surface-baseline.txt:23-24`; `backend/services/crm-service/src/test/java/com/opencrm/crm/deal/WinLossForecastServiceTest.java:1-273`; `backend/services/crm-service/src/test/java/com/opencrm/crm/deal/WinLossForecastControllerTest.java:1-83`; `backend/services/crm-service/src/test/java/com/opencrm/crm/config/CrmRouteAuthorizationSecurityTest.java:1-380` | **VERIFIED** (`crm-service` `771/771` unit/ArchUnit/security PASS; `0` Flyway) |
| 4 | **`DRG-467`** | `[BC-08-04]` PNR-gated in-flight revision/cancellation & post-PNR linked change orders (`order-service` `V1_7`) | `W43.1` | `backend/services/order-service/src/main/resources/db/migration/V1_7__change_orders_and_delivery_audit.sql:1-70`; non-`CASCADE` rollback `backend/services/order-service/src/main/resources/db/rollback/V1_7__drop_change_orders_and_delivery_audit.sql:1-19`; `backend/services/order-service/src/main/java/com/opencrm/order/change/ChangeOrderAction.java:1-11` (`ADD`/`MODIFY`/`RENEW`/`CANCEL`/`SUSPEND`/`RESUME`); `backend/services/order-service/src/main/java/com/opencrm/order/change/PnrCrossedException.java:1-48`; `backend/services/order-service/src/main/java/com/opencrm/order/change/ChangeOrderService.java:63-98`, `backend/services/order-service/src/main/java/com/opencrm/order/change/ChangeOrderService.java:156-220` (`reviseOrCancelInFlightLine` -> `409 PNR_CROSSED` post-PNR; idempotent linked `createChangeOrder`); `backend/services/order-service/src/main/java/com/opencrm/order/change/JdbcChangeOrderRepository.java:1-220`; `backend/services/order-service/src/test/java/com/opencrm/order/change/ChangeOrderServiceTest.java:1-226`; `backend/services/order-service/src/test/java/com/opencrm/order/change/ChangeOrderAndDeliveryAuditIntegrationTest.java:87-135` (`.target("1.7")`) | **VERIFIED (Unit PASS; PG16 IT compiled, deferred — §6.1)** (`order-service` `73/73` unit/fitness PASS) |
| 5 | **`DRG-468`** | `[BC-08-05]` Append-only SHA-256 delivery audit, `OrderState.FULFILLED` transition & flag-gated read API (`order-service` `V1_7`) | `W43.1` | `backend/services/order-service/src/main/resources/db/migration/V1_7__change_orders_and_delivery_audit.sql:1-70` (`orders.delivery_audit_entries`, 64-hex SHA-256 CHECK, `BEFORE UPDATE`/`BEFORE DELETE` immutability triggers); `backend/services/order-service/src/main/java/com/opencrm/order/audit/DeliveryAuditService.java:87-185` (`Isolation.SERIALIZABLE`, dual-append to `delivery_audit_entries` + BC-20 `AuditTrailService`, `OrderState.FULFILLED` only when all lines terminal and `>= 1` `DELIVERED`); `backend/services/order-service/src/main/java/com/opencrm/order/audit/DeliveryAuditController.java:30-50` (`@ConditionalOnProperty(name = "opencrm.saga.enabled", havingValue = "true")`, `GET /api/v1/orders/{orderId}/delivery-audit`, `404 ORDER_NOT_FOUND`); `backend/services/order-service/src/main/java/com/opencrm/order/audit/DeliveryAuditSecurityConfiguration.java:1-36`; `backend/services/order-service/src/test/java/com/opencrm/order/audit/DeliveryAuditServiceTest.java:1-131`; `backend/services/order-service/src/test/java/com/opencrm/order/audit/DeliveryAuditControllerSecurityTest.java:1-134`; `backend/services/order-service/src/test/java/com/opencrm/order/saga/SagaFeatureFlagGatingTest.java:1-115`; `backend/services/order-service/src/test/java/com/opencrm/order/OrderServiceScaffoldIntegrationTest.java:1-125` | **VERIFIED (Unit & Security PASS; PG16 IT compiled, deferred — §6.1)** (`order-service` `73/73` unit/fitness PASS; `opencrm.saga.enabled=false` preserved) |
| 6 | **`DRG-684`** | `[UI-CRM-01]` SLDS2 Angular Material CRM Lifecycle UI Wizard (`/crm-wizard`, Signals ONLY, ZERO NgRx, Opportunities copy) | `W43.2` | `frontend/apps/crm/src/app/crm-wizard/crm-lifecycle-wizard.model.ts:1-261` (5 stages `SUSPECT`..`OPPORTUNITY`, fail-closed refusals, Opportunities deep links); `frontend/apps/crm/src/app/crm-wizard/crm-lifecycle-wizard.store.ts:1-69` (Angular `signal`/`computed`, ZERO NgRx); `frontend/apps/crm/src/app/crm-wizard/crm-lifecycle-wizard.component.ts:1-404` (standalone `OnPush`, `<app-page-header>`, horizontal path, query-param resume); `frontend/apps/crm/src/app/app.routes.ts:36-41`; `frontend/apps/crm/src/app/layout/nav-items.ts:65-72`; `frontend/apps/crm/src/app/crm-wizard/crm-lifecycle-wizard.model.spec.ts:1-141` (`8/8`); `frontend/apps/crm/src/app/crm-wizard/crm-lifecycle-wizard.component.spec.ts:1-138` (`5/5`); `frontend/apps/crm/src/app/layout/nav-tabs.component.spec.ts:1-156`; `frontend/apps/crm/src/app/layout/sidebar.component.spec.ts:1-85` | **VERIFIED (Build/Lint/Typecheck/Vitest PASS; Browser UAT not run — §6.2)** (`21/21` Nx GREEN; `crm` `63/63` Vitest PASS) |
| 7 | **`DRG-525`** | `[BC-12-15]` Team agents readiness brief (**STRICTLY DOCS-ONLY / ZERO production code** honoring `ADR-034` `Proposed` hold) | `W43.3` | `docs/plans/drg-525-team-agents-readiness-brief.md:1-88` (`48` citations / `49` spans + `3` links, `0` errors; explicitly quotes `docs/adr/ADR-034-team-agent-definitions-and-deployment-gate.md:3`, `docs/adr/ADR-034-team-agent-definitions-and-deployment-gate.md:8` and preserves all 3 `NEEDS_OWNER (drg only)` decisions strictly open at `docs/plans/drg-525-team-agents-readiness-brief.md:71-85`) | **VERIFIED (HELD / DOCS-ONLY)** (`0` team-agent code, tables, or UI) |
| 8 | **`DRG-997`** | `product-service` app-only service token tenant semantics design spec (**STRICTLY DOCS-ONLY** honoring `ADR-036` `Proposed` & `NEEDS_OWNER`) | `W43.3` | `docs/plans/drg-997-product-service-app-token-tenant-design.md:1-179` (`83` citations / `112` spans + `2` links, `0` errors; grounds `docs/adr/ADR-036-account-tenant-ownership.md:3`, compares Options A/B/C at `docs/plans/drg-997-product-service-app-token-tenant-design.md:76-135`, preserves all 3 `NEEDS_OWNER (drg only)` decisions strictly open at `docs/plans/drg-997-product-service-app-token-tenant-design.md:162-177`) | **VERIFIED (DESIGN-ONLY / DOCS-ONLY)** (`0` unapproved `product-service` auth mutations) |

---

## 2. Complete Loop 5 Commit Ledger (`69ed873a..ac25c18c`)

All 6 non-merge worker commits across Waves 42–43 integrated cleanly (`76 files changed, +6,714 / -28` Loop 5 delta; `167 files changed, +17,057 / -97` cumulative Loops 4+5 over `origin/main` `6eb9ec5f`), with **100% first-review Architect `APPROVE` across all 6 slices (`6 / 6`, `0` reworks — `34` consecutive first-review `APPROVE`s across Waves 31–43)**:

| Wave / Task | Worker | Commit SHA | Issue(s) | Commit Subject |
|---|---|---|---|---|
| `W42.1` | `w01` | `e55551d4` | `DRG-466` | `feat(order-service): add per-line fulfillment orchestrator with PNR and compensations (DRG-466)` |
| `W42.2` | `w02` | `2cc6a6e5` | `DRG-996` | `feat(quote-service): add general priceStale flag and stale-price guard for all quotes (DRG-996)` |
| `W42.3` | `w03` | `221ddb9c` | `DRG-503` | `feat(crm-service): add base-currency win/loss correlation and weighted pipeline forecasting (DRG-503)` |
| `W43.1` | `w01` | `c07fdbbb` | `DRG-467`, `DRG-468` | `feat(order-service): add PNR-gated change orders and append-only delivery audit (DRG-467, DRG-468)` |
| `W43.2` | `w02` | `e0517cb4` | `DRG-684`, `DRG-996` | `feat(crm-ui): add guided CRM lifecycle wizard and QuoteDto priceStale parity (DRG-684, DRG-996)` |
| `W43.3` | `w03` | `69fb7758` | `DRG-525`, `DRG-997` | `docs(plans): add DRG-525 team-agents readiness brief and DRG-997 product-service app-token design spec` (`131` citations / `161` spans + `5` links, `0` errors) |

---

## 3. Verified Wave 44 Integrated Release-Candidate Gate Metrics (`ac25c18c`)

### 3.1 Flyway Ordering & Non-`CASCADE` Rollback Audit (`scripts/ci/check-flyway-order.sh`)
- **Result:** **`Flyway order check OK against origin/main`**.
- **Three Strictly Additive Migrations Landed in Loop 5 (`@drgamtd0` `CODEOWNERS` on `**/db/migration/`):**
  1. `backend/services/order-service/src/main/resources/db/migration/V1_6__fulfillment_orchestrator.sql:1-67` paired with single-transaction non-`CASCADE` rollback `backend/services/order-service/src/main/resources/db/rollback/V1_6__drop_fulfillment_orchestrator.sql:1-15` and `.target("1.6")` PG16 test (`backend/services/order-service/src/test/java/com/opencrm/order/fulfillment/FulfillmentOrchestratorIntegrationTest.java:90`, `backend/services/order-service/src/test/java/com/opencrm/order/fulfillment/FulfillmentOrchestratorIntegrationTest.java:121`).
  2. `backend/services/order-service/src/main/resources/db/migration/V1_7__change_orders_and_delivery_audit.sql:1-70` paired with single-transaction non-`CASCADE` rollback `backend/services/order-service/src/main/resources/db/rollback/V1_7__drop_change_orders_and_delivery_audit.sql:1-19` and `.target("1.7")` PG16 test (`backend/services/order-service/src/test/java/com/opencrm/order/change/ChangeOrderAndDeliveryAuditIntegrationTest.java:98`, `backend/services/order-service/src/test/java/com/opencrm/order/change/ChangeOrderAndDeliveryAuditIntegrationTest.java:131`).
  3. `backend/services/quote-service/src/main/resources/db/migration/V1_30__quote_price_stale.sql:1-7` paired with single-transaction non-`CASCADE` rollback `backend/services/quote-service/src/main/resources/db/rollback/V1_30__drop_quote_price_stale.sql:1-12` and `migrations("1.30")` PG16 test (`backend/services/quote-service/src/test/java/com/opencrm/quote/quote/QuotePriceStaleMigrationIntegrationTest.java:38`, `backend/services/quote-service/src/test/java/com/opencrm/quote/quote/QuotePriceStaleMigrationIntegrationTest.java:88`).
- **Repository Rollback Hygiene at `ac25c18c`:** **`60 / 60`** total repository rollback scripts in `src/main/resources/db/rollback/*.sql` have **`0`** executable `CASCADE` statements.

### 3.2 Full `19/19` Maven Reactor Unit Suite (`scripts/ci/backend-unit.sh` on `ac25c18c`)
- **Aggregate Result:** **`BUILD SUCCESS` — `6,917` tests run, `0` failures, `0` errors, `2` pre-existing skipped (`pricebook-service`), `0` Testcontainers started**.
- **Per-Module Breakdown (`19/19` reactor modules GREEN):**
  - `libs/common`: `429` (incl. `EventContractFitnessTest` `6/6` PASS)
  - `libs/security`: `139` (incl. `SecurityBaselineFitnessTest` `18/18` PASS)
  - `libs/rules-engine`: `55`
  - `libs/jev`: `66`
  - `libs/audit`: `16`
  - `crm-service`: `771` (`+11` over Loop 4; incl. ArchUnit & `CrmRouteAuthorizationSecurityTest`)
  - `gateway-service`: `191`
  - `pricing-service`: `1,086`
  - `pricebook-service`: `196` (`2` pre-existing skipped)
  - `product-service`: `468`
  - `quote-service`: `1,090` (`+27` over Loop 4; incl. `QuotePriceStaleTest` `5/5` & `LifecycleChangeMigrationGuardTest` `2/2`)
  - `ai-service`: `557`
  - `configuration-engine`: `288`
  - `approval-routing`: `325`
  - `document-generation`: `139`
  - `contract-asset-management`: `994`
  - `authorization-service`: `34`
  - `order-service`: `73` (`+18` over Loop 4; incl. `FulfillmentOrchestratorServiceTest`, `ChangeOrderServiceTest`, `DeliveryAuditServiceTest`, `DeliveryAuditControllerSecurityTest`, `SagaFeatureFlagGatingTest`, `OrderArchitectureFitnessTest`, `SagaArchitectureFitnessTest`)

### 3.3 Docker PostgreSQL 16 Integration Tests Status (`ac25c18c`)
- **Docker-less Run (Honest Disclosure — see §6.1):** Docker Desktop (`desktop-linux`) was stopped on the host after the 2026-12-11 restart and was **not** restarted unprompted. Consequently, `*IntegrationTest` classes in `order-service` (`FulfillmentOrchestratorIntegrationTest` `.target("1.6")`, `ChangeOrderAndDeliveryAuditIntegrationTest` `.target("1.7")`, `OrderServiceScaffoldIntegrationTest`) and `quote-service` (`QuotePriceStaleMigrationIntegrationTest` `.target("1.30")`) **compiled cleanly** under `-Punit-tests` and were **NOT executed** locally against Docker PostgreSQL 16. They MUST run in CI or once Docker Desktop is started.

### 3.4 Full `21/21` Nx Frontend Workspace (`scripts/ci/frontend.sh` on `ac25c18c`)
- **Aggregate Result:** **`100%` GREEN across all 21 Nx projects**:
  - `build`: `crm:build:production` PASS
  - `lint`: **`21 / 21`** Nx projects PASS
  - `typecheck`: **`21 / 21`** Nx projects PASS
  - `test`: **`21 / 21`** Nx projects Vitest PASS (incl. `shared-models` `backend-fe-contract-parity.spec.ts` `7/7`, `crm` `crm-lifecycle-wizard.model.spec.ts` `8/8`, `crm-lifecycle-wizard.component.spec.ts` `5/5`, `shell.component.spec.ts` `19/19`; zero NgRx, zero Jasmine spies)

### 3.5 Fresh GitNexus Analysis (`ac25c18c`, UNWAIVED Risk Reporting)
- **Index Summary:** `81,290` nodes | `196,144` edges | `2,235` clusters | `1,207` execution flows (FTS unavailable under load-only policy; non-FTS graph queries operational).
- **Loop 5 Compare (`detect-changes --scope compare --base-ref 69ed873a`):** `76` files, `778` symbols, `Affected processes: 0`, `Risk level: low`.
- **Cumulative Loops 4+5 vs. `origin/main` (`detect-changes --scope compare --base-ref origin/main` / `6eb9ec5f..ac25c18c`):** **`LISTING CAPPED`**, `167` files, `1,872` symbols, **`107` affected processes**, **`Risk level: critical`** (**UNWAIVED**).
- **Working-Tree Check (`detect-changes --scope all`):** `No changes detected.` (clean).

---

## 4. Standing Holds & Forbidden-Path Audit (`69ed873a..ac25c18c`)

- **Forbidden Paths Audit (`HELD_PATHS_CLEAN`):** **`0` violations** across `69ed873a..ac25c18c` — zero edits to `**/application*.yml`, `DocumentApplyOrchestrator.java`, `gateway-service/**`, `backend/libs/**`, `frontend/proxy.conf.json`, `frontend/package*.json`, `.github/**`, `Jenkinsfile`, `docs/ci-contract.yaml`, `scripts/ci/**`, or `docs/adr/**`.
- **Code & Framework Guardrails:** `0` literal `KafkaTemplate`, `convertAndSend`, or `"system"` actor fallback strings in production Java; `0` static `EventContractRegistry` imports; `0` second `SecurityFilterChain` definitions; `0` `@ngrx` imports or Jasmine spies; `0` team-agent production code (`DRG-525`); `0` `product-service` auth mutations (`DRG-997`).
- **Standing Runtime & Governance Holds Verified Untouched at `ac25c18c`:**

| Standing Hold / Invariant | Committed State (`ac25c18c`) | Verified Citation (`path:line` on `ac25c18c`) | Status |
|---|---|---|---|
| `approvals.legacy-local-read-enabled` (`ADR-005` dual-read hold) | **`true`** | `backend/services/quote-service/src/main/resources/application.yml:95` | **HELD / SAFE** |
| `opencrm.saga.enabled` (Q2R saga listener, sweeper & `/api/v1/orders/{id}/delivery-audit`) | **`false`** | `backend/services/order-service/src/main/resources/application.yml:37-38`; `backend/services/order-service/src/main/java/com/opencrm/order/audit/DeliveryAuditController.java:30` | **HELD / OFF** |
| `opencrm.outbox.relay.enabled` (`ADR-018` outbox relay) | **`false`** | `backend/libs/common/src/main/java/com/opencrm/common/event/OutboxProperties.java:15-25` | **HELD / OFF** |
| `opencrm.contract.subscription-source` (`ADR-024 D-02` strangler) | **`quote-accepted`** (direct `QuoteAccepted` path unchanged) | `docs/adr/ADR-024-order-orchestration-context.md:44`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/event/QuoteAcceptedEventConsumer.java:67-77` | **HELD / INTACT** |
| `DRG-560` / `DRG-1036` submitter & decider allowlists | **Empty defaults** | `backend/services/approval-routing/src/main/resources/application.yml:67-72`; `backend/services/approval-routing/src/main/java/com/opencrm/approval/config/ApprovalDeciderProperties.java:16-27` | **HELD / EMPTY** |
| CRM Kafka consumer, Jev & amendment-reforecast flags | **`false`** | `backend/services/crm-service/src/main/resources/application.yml:61`, `backend/services/crm-service/src/main/resources/application.yml:109`, `backend/services/crm-service/src/main/resources/application.yml:140-147`; `backend/services/crm-service/src/main/java/com/opencrm/crm/reforecast/AmendmentReforecastService.java:40` | **HELD / OFF** |
| `opencrm.amendment.s4.enabled` & `document-path-tenants` (`DRG-584`) | **`false`** / **`""`** | `backend/services/contract-asset-management/src/main/resources/application.yml:87-90` | **HELD / SAFE** |
| `opencrm.pricing.ramp.enabled` & `acv-version` | **`false`** / **`legacy`** | `backend/services/pricing-service/src/main/resources/application.yml:110-117`; `backend/services/quote-service/src/main/resources/application.yml:121-122` | **HELD / SAFE** |
| `opencrm.jev.*.enabled` (`ADR-015` Jev advisory across services) | **`false`** (`transport: noop`) | `backend/libs/jev-decision/src/main/java/com/opencrm/jev/JevProperties.java:14-54`; `backend/services/quote-service/src/main/resources/application.yml:107-117` | **HELD / OFF** |
| `opencrm.ai.enrichment.enabled` (`DRG-513` default-off gate) | **`false`** (Java default) | `backend/services/ai-service/src/main/java/com/opencrm/ai/enrichment/EnrichmentProperties.java:11-18` | **HELD / OFF** |
| `ADR-034` (`DRG-525` team agents) & `ADR-036` (`DRG-997` tenant ownership) | **`Proposed` (NOT accepted)** | `docs/adr/ADR-034-team-agent-definitions-and-deployment-gate.md:3-8`; `docs/adr/ADR-036-account-tenant-ownership.md:3-5` | **HELD / PROPOSED** |

---

## 5. Cumulative Sprint 2 Progress Summary (Loops 1–5)

- **Loop 1 (Waves 27–30):** 12 P0/Critical/High issues verified & merged (PR `#1368`).
- **Loop 2 (Waves 31–34):** 12 High-Priority issues verified & merged (PR `#1369`).
- **Loop 3 (Waves 35–37):** 12 Medium-Backlog issues verified & accepted (`docs/plans/sprint-02-loop-03-acceptance-verification.md:1-132`).
- **Loop 4 (Waves 38–41):** 12 Medium-Backlog issues verified & accepted (`docs/plans/sprint-02-loop-04-acceptance-verification.md:1-148`; PR `#1385` open).
- **Loop 5 (Waves 42–44):** Final 8 remaining unworked `OPEN-CRM-CPQ` issues verified at `ac25c18c` (**`56` Sprint 2 issues complete across Loops 1–5**; **`34` consecutive first-review Architect `APPROVE`s across Waves 31–43**; **`60 / 60`** non-`CASCADE` repository rollback scripts).
- **Cumulative Loops 4+5 Diff Over `origin/main` (`6eb9ec5f..ac25c18c`):** `167 files changed, +17,057 / -97`.

---

## 6. Honest Known Gaps & Disclosures

1. **Docker Desktop Daemon Stopped on Host (Docker-less Loop 5 Run):** `*IntegrationTest` classes in `order-service` (`FulfillmentOrchestratorIntegrationTest` `.target("1.6")`, `ChangeOrderAndDeliveryAuditIntegrationTest` `.target("1.7")`, `OrderServiceScaffoldIntegrationTest`) and `quote-service` (`QuotePriceStaleMigrationIntegrationTest` `.target("1.30")`) **compiled cleanly** under `-Punit-tests` and were **NOT executed** locally against Docker PostgreSQL 16 because Docker Desktop (`desktop-linux`) was stopped on the host after the 2026-12-11 restart (and agents never restart Docker unprompted). They MUST run in CI or once Docker Desktop is started.
2. **Browser UAT Scripts Not Executed:** Playwright UAT scripts (`uat-cdk-ux.mjs`, `uat-crm-smoke.mjs`, `uat-full.mjs`, `chaos-crm.mjs`, `uat-jev-local.mjs`) did not run against a live browser for the new `/crm-wizard` screen (`21/21` Nx Vitest/lint/typecheck/build GREEN).
3. **GitNexus Cumulative `Risk level: critical` & `LISTING CAPPED` (UNWAIVED):** Cumulative Loops 4+5 vs `origin/main` (`167 files, 1,872 symbols, 107 processes, Risk level: critical`) surfaced honestly without waiving (with FTS unavailable under load-only policy; `.gitnexus/` is absent in this isolated worker worktree `w02`, and all GitNexus metrics quoted above come directly from the integration worktree's fresh Wave 44 run).
4. **Linear MCP (`Unauthorized`) & Notion MCP (`401 unauthorized`):** Both external MCPs were unavailable after the 2026-12-11 server restart; zero external tracker content was fabricated, and Loop 4 PR `#1385` updates remain queued in `.factory-live/sprint-02/loop-04/pending-linear-updates.md`.
5. **Held & `NEEDS_OWNER (drg only)` Decisions Preserved Unresolved:** `ADR-034` (`Proposed`, `DRG-525` ZERO code — `docs/plans/drg-525-team-agents-readiness-brief.md:71-85`), `ADR-036` & `DRG-997` Options A/B/C (ZERO `product-service` auth mutations — `docs/plans/drg-997-product-service-app-token-tenant-design.md:162-177`), plus `@drgamtd0` `CODEOWNERS` review on `V1_6`, `V1_7`, `V1_30`, and mandatory `DEC-037` sign-off / explicit owner (`drg`) confirmation before pushing any Loop 5 PR.
