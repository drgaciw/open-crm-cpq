# Sprint 2 — Loop 2 Acceptance & Release-Candidate Revalidation Report

- **Run ID:** `20261207-123040`
- **Sprint / Loop:** Sprint 2 — Loop 2 (12 High-Priority Issues, Waves 31–34)
- **Loop 1 Base Commit (PR `#1368` head):** `b4fc431e` (`origin/main` = `42e97690`)
- **Verified Wave 33 Integration HEAD:** `669abda6` (`669abda6dc622b8b7aae5a85412c989534082fc7`)
- **Diff Footprint:** `84 files changed, 7,670 insertions(+), 175 deletions(-)` over `b4fc431e` (`186 files changed, +14,210 / -594` cumulative over `42e97690`)
- **Decision Authority:** `DEC-030` (12-issue Sprint 2 Loop 2 plan + mandatory stop-before-Loop-3 gate after `DEC-031`)
- **Architect Reviews:** **100% first-review `APPROVE`** across Waves 31, 32, and 33 (`9 / 9` slices, `0` reworks)
- **Overall Gate Status at `669abda6`:** **ACCEPTED / GREEN FOR STOP-BEFORE-LOOP-3 GATE** (subject to explicit Honest Known Gaps & Disclosures in §6)

---

## 1. Executive Summary & 12-Issue Acceptance Matrix (`669abda6`)

Every `path:line` citation below is grounded directly in `669abda6` and programmatically verified via `git show 669abda6:<path>` (`TOTAL ERRORS: 0`).

| # | Linear Issue | Title / Scope | Wave / Task | Verified Code & Doc Grounding (`path:line` on `669abda6`) | Disposition |
|---|---|---|---|---|---|
| 1 | **`DRG-1036`** | C-4 enablement gate: decider allowlist pinned to `quote-service` + BC-20 decision audit record | `W31.1` | `backend/services/approval-routing/src/main/java/com/opencrm/approval/config/ApprovalDeciderProperties.java:17,25` (`opencrm.approvals.deciders`, empty default `clientIds`); `backend/services/approval-routing/src/main/java/com/opencrm/approval/config/ApprovalDeciders.java:21`; `backend/services/approval-routing/src/main/java/com/opencrm/approval/amendment/AmendmentApprovalSecurityConfiguration.java:33,40-41` (`ApprovalDeciders` strictly separate from `ApprovalSubmitters`); `backend/services/approval-routing/src/main/java/com/opencrm/approval/amendment/AmendmentApprovalService.java:79-80,85` (`AMENDMENT_APPROVAL_APPROVED`, `AMENDMENT_APPROVAL_REJECTED`, BC-20 `AuditTrailService`) | **VERIFIED** (`approval-routing` `300` unit + `28/28` PG16 ITs PASS; `DRG-560` holds intact) |
| 2 | **`DRG-1007`** | `[Deal desk #5]` Validate the amendment `approvalRef` against a real approved row | `W31.1`, `W31.2`, `W32.1`, `W33.3` | **`approval-routing`:** `backend/services/approval-routing/src/main/java/com/opencrm/approval/controller/InternalApprovalVerificationController.java:19,26-31` (`GET /api/v1/approvals/internal/verify`, `Internal.Invoke`); `backend/services/approval-routing/src/main/java/com/opencrm/approval/service/ApprovalRefVerificationService.java:32,42,53-56,64,71` (`NOT_FOUND`, `TENANT_MISMATCH`, `SUPERSEDED`, `NOT_APPROVED`, `VALID_APPROVED`). **`pricing-service`:** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/RestApprovalRefVerifier.java:31,131`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:45-46,62`. **`contract-asset-management`:** `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/RestApprovalRefVerifier.java:31,59` (`serviceToken()`); `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/AmendmentWorkflow.java:58-60,81,440` (`approveTx`). **Entra manifest:** `infra/entra/opencrm-identity.json:92-95,122-125` (`contract-asset-management` + `pricing-service` `Internal.Invoke`) | **VERIFIED** (`SecurityBaselineFitnessTest` `18/18`; `approval-routing` `28/28`, `pricing-service` `105/105`, CAM `248/248` PG16 ITs PASS) |
| 3 | **`DRG-1006`** | `[Deal desk #4]` BFF endpoints to decide amendment approvals (PR `#1357` independent AC verification) | `W32.2` | `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/AmendmentApprovalBffController.java:19,25,30` (`/api/v1/quotes/{quoteId}/amendment-approvals`); `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/AmendmentApprovalBff.java:34,43,49`; `backend/services/quote-service/src/test/java/com/opencrm/quote/approval/AmendmentApprovalBffTest.java:50-61` | **VERIFIED** (`quote-service` `1,037` unit + `84/84` PG16 ITs PASS; quote status never flipped on amendment decision) |
| 4 | **`DRG-1005`** | `[Deal desk #3]` Role-scoped inbox showing server SLA and escalation reason | `W31.1`, `W32.2`, `W32.3` | **Backend (`quote-service`):** `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalRequestDto.java:32-34` (`slaDeadline`, `escalatedFromTier`, `escalatedAt`); `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalService.java:140,823-824` (`toDtoFromRouting` preserves SLA/escalation); `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalMatrixBff.java:93` (`listPendingApprovals`). **Frontend (`shared-models` + `cpq-approvals`, ADR-013 BFF-only):** `frontend/libs/shared/models/src/lib/approval.model.ts:81-83,97`; `frontend/libs/cpq/approvals/src/lib/approval.service.ts:146-152,210,224` (`GET /api/v1/quotes/approvals/inbox`, `getHistory`, `addComment`); `frontend/libs/cpq/approvals/src/lib/approvals-inbox/approvals-inbox.component.ts:191-192,208,272,675` (`escalation-badge`, `sla-overdue-badge`, `approval-detail-panel`, `submitComment`) | **VERIFIED** (`quote-service` `1,037` unit; `shared-models` `36/36`, `cpq-approvals` `32/32` Vitest PASS; zero direct `/api/v1/approvals/**` calls) |
| 5 | **`DRG-1025`** | `[Pricing F13]` Approver-role and threshold matrix for pricing policies | `W33.2` | `docs/plans/drg-1025-pricing-approver-threshold-matrix.md:3,15,28,45` (all 10 triggers traced to code; `Proposed, not adopted` status and all 3 `NEEDS_OWNER (drg only)` decisions explicitly preserved unresolved; zero invented roles/thresholds) | **VERIFIED** (read-only code-grounded traceability matrix; `0` citation errors) |
| 6 | **`DRG-1024`** | `[Pricing F9]` Lift `REQ-PRC-002` usage-tier rating into Linear `DRG-337` & Notion `BC-03-12` (`AC-UT-1..7`) | `W31.2`, `W32.1` | `backend/services/pricing-service/src/test/java/com/opencrm/pricing/ratetier/RateTierDeterminismAndParityTest.java:28,70,111` (`GRADUATED`, `VOLUME`, `STAIRSTEP` worked examples & boundaries); `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/rating/UsagePeriodRateCalculatorTest.java:28,64,97` (CAM usage-tier rating & frozen-period coverage) | **VERIFIED IN CODE** (`pricing-service` `1,053` unit + CAM `971` unit PASS; Linear `DRG-337` update queued for owner gate; Notion `401` disclosed in §6) |
| 7 | **`DRG-1022`** | `[Pricing F12]` One shared NFR block + ISO 4217 `CurrencyRounding` fix + 100-replay determinism | `W31.2`, `W33.2` | `docs/backlog/NFR-pricing-shared.md:6,16,39,60,125` (`NFR-PRC-1..6`; `NFR-PRC-5` targets explicitly `NEEDS_OWNER (drg)`); `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:63,414`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:55,334`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:50,300` (ISO 4217 `CurrencyRounding.round` replacing fixed scale-2) | **VERIFIED** (`pricing-service` `1,053` unit + `105/105` PG16 ITs PASS; JPY 0 / USD 2 / KWD 3 + 100-replay determinism) |
| 8 | **`DRG-573`** | Conversion pricing policy for on-prem to SaaS (`CurrencyRounding` + Scenario 3 AC verification) | `W31.2` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:50-53,300`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/conversion/ConversionPricingServiceTest.java:1-50` | **VERIFIED** (`pricing-service` `1,053` unit + `105/105` PG16 ITs PASS) |
| 9 | **`DRG-571`** | Maintenance pricing policy (`CurrencyRounding` + Scenarios 2 & 4 AC verification) | `W31.2` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:55-58,334`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/maintenance/MaintenancePricingServiceTest.java:1-50` | **VERIFIED** (`pricing-service` `1,053` unit + `105/105` PG16 ITs PASS) |
| 10 | **`DRG-576`** | Catalog product relationship and lifecycle-eligibility model | `W33.1` | `backend/services/product-service/src/main/java/com/opencrm/product/relationship/ProductRelationshipInternalController.java:26,33,40`; `backend/services/product-service/src/test/java/com/opencrm/product/relationship/ProductRelationshipServiceTest.java:109`; `backend/services/product-service/src/test/java/com/opencrm/product/relationship/ProductRelationshipAuthorizationTest.java:191,222` | **VERIFIED** (`product-service` `468` unit + `130/130` PG16 ITs PASS) |
| 11 | **`DRG-584`** | S6: Amendment event contract (`QuoteAcceptedEvent` fields) and per-tenant legacy-path gating | `W32.1` | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/event/AmendmentRoutingFlag.java:23,36,55` (empty default allowlist); `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/event/QuoteAcceptedEventRoutingTest.java:49`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyLegacyIsolationTest.java:1-40`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/AmendmentEventChainIntegrationTest.java:1-40` (`DocumentApplyOrchestrator.java` untouched) | **VERIFIED** (CAM `971` unit + `248/248` PG16 ITs PASS; `document-path-tenants=""` held) |
| 12 | **`DRG-507`** | `[SAGA-03]` Saga observability dashboard (backend + `V1_5` BC-20 audit + Angular `/sagas` UI) | `W31.3`, `W32.3` | **Backend (`order-service`):** `backend/services/order-service/src/main/resources/db/migration/V1_5__audit_entries.sql:11,37,41` + non-`CASCADE` rollback `backend/services/order-service/src/main/resources/db/rollback/V1_5__revert_audit_entries.sql:6-9`; `backend/services/order-service/src/main/java/com/opencrm/order/saga/config/SagaProperties.java:64` (`stuckAlertAfter = 15m`); `backend/services/order-service/src/main/java/com/opencrm/order/saga/observability/SagaObservabilityService.java:108-109,125-126,167` (`SERIALIZABLE` tx + BC-20 `AuditTrailService`); `backend/services/order-service/src/main/java/com/opencrm/order/saga/observability/SagaObservabilityController.java:41,50,59,65,76` (`@ConditionalOnProperty(name = "opencrm.saga.enabled", havingValue = "true")`); `backend/services/order-service/src/main/java/com/opencrm/order/saga/observability/SagaObservabilitySecurityConfiguration.java:27`; `backend/services/order-service/src/test/java/com/opencrm/order/OrderServiceScaffoldIntegrationTest.java:94,108` (`theServiceDeclaresNoEndpointOrController` unchanged); `backend/services/order-service/src/test/java/com/opencrm/order/OrdersBaselineMigrationIntegrationTest.java:263` (`.target("1.5")`); `backend/services/order-service/src/test/java/com/opencrm/order/saga/observability/SagaObservabilityIntegrationTest.java:245` (`verifyChainIntegrity`). **Frontend (`apps/crm`):** `frontend/apps/crm/src/app/sagas/saga-observability.service.ts:36,63,73`; `frontend/apps/crm/src/app/sagas/saga-observability.component.ts:146,251,759,783`; `frontend/apps/crm/src/app/app.routes.ts:93` (`/sagas` lazy route) | **VERIFIED** (`order-service` `55` unit + `36/36` PG16 ITs PASS; `crm` `50/50` Vitest + production build PASS; `opencrm.saga.enabled=false` held) |

---

## 2. Complete Loop 2 Commit Ledger (`b4fc431e..669abda6`)

All 9 non-merge worker commits across Waves 31–33 integrated cleanly with **100% first-review Architect `APPROVE` (`9/9`, `0` reworks)** (`84 files changed, +7,670 / -175` over `b4fc431e`; `186 files changed, +14,210 / -594` cumulative over `42e97690`):

| Wave / Task | Worker | Commit SHA | Issue(s) | Commit Subject |
|---|---|---|---|---|
| `W31.1` | `w01` | `31405960` | `DRG-1036`, `DRG-1007`, `DRG-1005` | `feat(approval-routing): add separate ApprovalDeciders allowlist + BC-20 decision audit, internal approval verify endpoint, and SLA inbox proof (DRG-1036, DRG-1007, DRG-1005)` |
| `W31.2` | `w02` | `915a7c07` | `DRG-1022`, `DRG-1007`, `DRG-1024`, `DRG-573`, `DRG-571` | `feat(pricing): apply ISO 4217 CurrencyRounding, fail-closed ApprovalRefVerifier, and DRG-1024/573/571 AC coverage (DRG-1022, DRG-1007)` |
| `W31.3` | `w03` | `22a21d76` | `DRG-507` | `feat(order-service): add DRG-507 saga observability backend, V1_5 BC-20 audit entries, and feature-gated ops API` |
| `W32.1` | `w01` | `f70d2a4c` | `DRG-1007`, `DRG-1024`, `DRG-584` | `feat(cam): wire fail-closed ApprovalRefVerifier into AmendmentWorkflow.approveTx and verify DRG-1024/DRG-584 ACs (DRG-1007)` |
| `W32.2` | `w02` | `cfcef1e1` | `DRG-1005`, `DRG-1006` | `feat(quote-service): DRG-1005 server SLA/escalation sync & DRG-1006 AC verification` |
| `W32.3` | `w03` | `87bace0e` | `DRG-1005`, `DRG-507` | `feat(frontend): wire DRG-1005 role-scoped approvals inbox/SLA/history and DRG-507 saga observability dashboard` |
| `W33.1` | `w01` | `b8603967` | `DRG-576` | `test(product-service): cover DRG-576 effective-date boundaries, all 7 LifecycleAction rules, and internal GET allowed-transitions RBAC` |
| `W33.2` | `w02` | `5f3d1bbe` | `DRG-1022`, `DRG-1025` | `docs(pricing): add DRG-1022 NFR-pricing-shared and DRG-1025 approver threshold matrix` |
| `W33.3` | `w03` | `1fdf9461` | `DRG-1007` (Entra sync) | `chore(entra): add contract-asset-management Internal.Invoke workload identity for DRG-1007 verification` |

---

## 3. Verified Wave 34 Integrated Release-Candidate Gate Metrics (`669abda6`)

### 3.1 Flyway Ordering & Non-`CASCADE` Rollback Audit (`scripts/ci/check-flyway-order.sh`)
- **Result:** `Flyway order check OK against origin/main`.
- **Single Additive Migration Landed in Loop 2:**
  - `backend/services/order-service/src/main/resources/db/migration/V1_5__audit_entries.sql:11,37,41` paired with non-`CASCADE` manual rollback `backend/services/order-service/src/main/resources/db/rollback/V1_5__revert_audit_entries.sql:6-9` and `.target("1.5")` PG16 rollback/remigrate test (`OrdersBaselineMigrationIntegrationTest.java:263`).
- **Repository Rollback Hygiene at `669abda6`:** **53 / 53** rollback scripts under `backend/**/src/main/resources/db/rollback/*.sql` are non-`CASCADE` (`0` executable `CASCADE` statements).

### 3.2 Full `19/19` Maven Reactor Unit Suite (`scripts/ci/backend-unit.sh` on `669abda6`)
- **Aggregate Result:** **`BUILD SUCCESS` — `6,655` tests run, `0` failures, `0` errors, `2` pre-existing skipped (`pricebook-service`), `0` Testcontainers started.**
- **Per-Module Breakdown (`19/19` reactor modules GREEN):**
  - `libs/common`: `422` (`EventContractFitnessTest` `6/6` PASS)
  - `libs/security`: `139` (`SecurityBaselineFitnessTest` `18/18` PASS, incl. `entraManifestMatchesTheCode` after `W33.3`)
  - `libs/rules-engine`: `55`
  - `libs/jev-decision`: `66`
  - `libs/audit`: `16`
  - `crm-service`: `725`
  - `gateway-service`: `191`
  - `pricing-service`: `1,053`
  - `pricebook-service`: `196` (`2` pre-existing skipped)
  - `product-service`: `468`
  - `quote-service`: `1,037`
  - `ai-service`: `500`
  - `configuration-engine`: `288`
  - `approval-routing`: `300`
  - `document-generation`: `139`
  - `contract-asset-management`: `971`
  - `authorization-service`: `34`
  - `order-service`: `55`

### 3.3 Combined Docker PostgreSQL 16 Integration Suite Across All 6 Modified/Audited Services (`669abda6`)
- **Aggregate Result:** **`631 / 631 PASS` (`0` failures, `0` errors, `0` skipped):**

| Backend Service | Docker PG16 ITs Passed | Highlights |
|---|---:|---|
| `pricing-service` | **105 / 105** | Full `pricing-service` PG16 integration suite |
| `product-service` | **130 / 130** | Full `product-service` PG16 integration suite incl. `DRG-576` relationship & eligibility ITs |
| `quote-service` | **84 / 84** | Full `quote-service` PG16 integration suite incl. approval projection, route isolation, ramp & continuation ITs |
| `approval-routing` | **28 / 28** | Full `approval-routing` PG16 integration suite incl. `DRG-1036` BC-20 audit & `DRG-1007` verification |
| `contract-asset-management` | **248 / 248** | Full CAM PG16 integration suite incl. `DRG-1007` `:record-approval` verification, `DRG-1024` usage rating & `DRG-584` S6 event chain |
| `order-service` | **36 / 36** | `OrderServiceScaffoldIntegrationTest` `6/6` (`theServiceDeclaresNoEndpointOrController` unchanged), `OrdersBaselineMigrationIntegrationTest` `5/5` (`.target("1.5")`), `SagaObservabilityIntegrationTest` `2/2` (BC-20 `verifyChainIntegrity()`), `SubmitOrderIntegrationTest` `7/7`, `Q2rSagaFaultInjectionIntegrationTest` `16/16` |
| **Total (6 Services)** | **631 / 631** | **`0` failures, `0` errors, `0` skipped** |

### 3.4 Full `21/21` Nx Frontend Workspace (`scripts/ci/frontend.sh` on `669abda6`)
- **Aggregate Result:** **`100%` GREEN across all 21 Nx projects:**
  - `crm:build:production`: **1 / 1 PASS** (lazy `/sagas` chunk generated)
  - `lint`: **21 / 21 PASS**
  - `typecheck`: **21 / 21 PASS**
  - `test` (Vitest): **21 / 21 PASS**, including `shared-models` **36 / 36**, `cpq-approvals` **32 / 32**, and `crm` **50 / 50**

---

## 4. Standing Holds & Forbidden-Path Audit (`b4fc431e..669abda6`)

- **Forbidden Paths Touched (`b4fc431e..669abda6`):** **`0` violations** — `DocumentApplyOrchestrator.java`, `gateway-service/**`, `backend/libs/**`, all `application*.yml` files, `.github/**`, `Jenkinsfile`, `docs/ci-contract.yaml`, `scripts/ci/**`, `frontend/proxy.conf.json`, and `frontend/package*.json` are **100% untouched**.
- **Code Guardrails:** `0` literal `KafkaTemplate`, `convertAndSend`, or `"system"` actor fallback strings in production Java; `0` `@ngrx` imports; ADR-013 BFF-only preserved across `cpq-approvals` and `cpq-quotes`.
- **Standing Runtime Holds Verified Untouched at `669abda6`:**

| Standing Hold / Invariant | Committed State (`669abda6`) | Verified Citation (`path:line` on `669abda6`) | Status |
|---|---|---|---|
| `approvals.legacy-local-read-enabled` (ADR-005 dual-read hold) | **`true`** | `backend/services/quote-service/src/main/resources/application.yml:95`; `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalService.java:65` | **HELD / SAFE** |
| `opencrm.saga.enabled` (Q2R saga listener, sweeper & `/api/v1/sagas` controller) | **`false`** | `backend/services/order-service/src/main/resources/application.yml:37-38`; `backend/services/order-service/src/main/java/com/opencrm/order/saga/observability/SagaObservabilityController.java:41` | **HELD / OFF** |
| `opencrm.outbox.relay.enabled` (ADR-018 outbox relay) | **`false`** | `backend/libs/common/src/main/java/com/opencrm/common/event/OutboxProperties.java:14,25` | **HELD / OFF** |
| `DRG-560` / `DRG-1036` submitter & decider allowlists | **Empty defaults** | `backend/services/approval-routing/src/main/java/com/opencrm/approval/config/ApprovalDeciderProperties.java:25` (zero `application*.yml` allowlist values; zero gateway routes) | **HELD / EMPTY** |
| `opencrm.amendment.s4.enabled` & `#749` `AssetLifecycleReadiness` | **`false`** / **`false`** | `backend/services/contract-asset-management/src/main/resources/application.yml:86-88`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/AssetLifecycleReadiness.java:24,30-38` | **HELD / OFF** |
| `opencrm.amendment.routing.document-path-tenants` (`DRG-584`) | **`""`** (empty) | `backend/services/contract-asset-management/src/main/resources/application.yml:90`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/event/AmendmentRoutingFlag.java:36` | **HELD / EMPTY** |
| `opencrm.pricing.ramp.enabled` & `acv-version` & `line-rules.enabled` | **`false`** / **`legacy`** / **`false`** | `backend/services/pricing-service/src/main/resources/application.yml:108-117`; `backend/services/quote-service/src/main/resources/application.yml:121-122` | **HELD / SAFE** |
| `opencrm.jev.*.enabled` (ADR-015 Jev advisory across services) | **`false`** (`transport: noop`) | `backend/libs/jev-decision/src/main/java/com/opencrm/jev/JevProperties.java:13,17,54`; `backend/services/quote-service/src/main/resources/application.yml:107-117` | **HELD / OFF** |
| ADR-013 BFF-only approval writes & Zero NgRx | **Enforced** | `frontend/libs/cpq/approvals/src/lib/approval.service.ts:146-152,210,224` (`/api/v1/quotes/**` only; `0` `@ngrx` in `shared-models`, `cpq-approvals`, `apps/crm/src/app/sagas`) | **HELD / ENFORCED** |

---

## 5. Cross-Service Integration & Governance Verification

- **End-to-End `DRG-1007` Approval Reference Verification:** `approval-routing` (`InternalApprovalVerificationController`) <-> `pricing-service` (`RestApprovalRefVerifier`) & `contract-asset-management` (`RestApprovalRefVerifier` -> `AmendmentWorkflow.approveTx`) <-> `infra/entra/opencrm-identity.json` (`contract-asset-management` & `pricing-service` `Internal.Invoke` workload entries), verified by `SecurityBaselineFitnessTest` **18/18 PASS**.
- **End-to-End `DRG-1005` Role-Scoped Inbox & SLA:** `approval-routing` -> `quote-service` (`ApprovalRequestDto` + `ApprovalService.toDtoFromRouting` + `ApprovalMatrixBff`) -> Angular `shared-models` + `cpq-approvals` (`GET /api/v1/quotes/approvals/inbox`, SLA deadline/overdue badge, escalation chip, quote-BFF history & comments).
- **End-to-End `DRG-507` Saga Observability:** `order-service` `V1_5__audit_entries.sql` + `SagaObservabilityController` (`@ConditionalOnProperty(opencrm.saga.enabled=true)`) + `SERIALIZABLE` BC-20 `AuditTrailService` chain integrity -> Angular `/sagas` dashboard (`DataTableComponent` + signals + graceful `404`/`503` disabled-flag banner).

---

## 6. Honest Known Gaps & Disclosures

1. **Notion MCP Unavailable (`401 unauthorized`):** `notionApi` MCP returned `401 unauthorized` (`Authorization header must use the format "Bearer <token>"`); zero Notion pages were synced or fabricated (including `DRG-1024` Notion `BC-03-12`).
2. **Post-Merge GitNexus Gate:** Post-merge GitNexus `analyze --force --index-only` + `detect-changes` runs centrally immediately after `W34.1` merges (isolated worker worktrees report `GITNEXUS_ABSENT`); any `HIGH`/`CRITICAL` risk will be surfaced unwaived in `DEC-031`.
3. **Docker PG16 IT Service Coverage Boundary:** Docker PostgreSQL 16 integration tests covered all 6 modified/audited backend services (`631/631` PASS); untouched sibling services (`crm-service`, `pricebook-service`, `ai-service`, `configuration-engine`, `document-generation`, `authorization-service`, `gateway-service`) were verified via the full `19/19` Maven reactor unit suite (`6,655` run / `0` fail / `0` error / `2` pre-existing skipped in `pricebook-service`), not Docker ITs.
4. **Headless Frontend Gate vs. Live Browser UAT:** Live browser UAT scripts (`uat-cdk-ux.mjs`, `uat-crm-smoke.mjs`, `uat-full.mjs`, `chaos-crm.mjs`, `uat-jev-local.mjs`) were not executed in this headless release-candidate gate; frontend changes were verified via `scripts/ci/frontend.sh` (`crm:build:production` + `21/21` lint/typecheck/Vitest).
5. **Open Owner Decisions & `CODEOWNERS` Review:** `DRG-1022` `NFR-PRC-5` performance targets (`docs/backlog/NFR-pricing-shared.md:125-131`) and `DRG-1025` all 3 `NEEDS_OWNER (drg only)` items (`docs/plans/drg-1025-pricing-approver-threshold-matrix.md:45`) remain explicitly open for owner `drg`; `DRG-1024` Linear `DRG-337` update awaits owner approval at the Loop 2 pause gate; `@drgamtd0` `CODEOWNERS` review applies to `backend/services/order-service/src/main/resources/db/migration/V1_5__audit_entries.sql` (`**/db/migration/`).
6. **Mandatory Stop-Before-Loop-3 Gate (`DEC-030`):** No Loop 2 PR has been pushed, no Loop 2 Linear updates (including `DRG-337`) have been made, and Sprint 2 Loop 3 has **not** started pending explicit owner approval.
