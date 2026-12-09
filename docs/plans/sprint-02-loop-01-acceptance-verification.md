# Sprint 2 — Loop 1 Acceptance & Release-Candidate Revalidation Report (`DRG-1021`)

- **Run ID:** `20261207-123040`
- **Sprint / Loop:** Sprint 2 — Loop 1 (Top 12 Urgent / High Remediation & Baseline Stabilization Issues, Waves 27–30)
- **Base Commit (`origin/main`):** `42e97690`
- **Verified Integration HEAD:** `109c01cf` (`109c01cfa16ee31cd17206c2735596d1aa007fbc`) — `112 files changed, 6,394 insertions(+), 422 deletions(-)`
- **Decision Authority:** `DEC-028` (12-issue Sprint 2 Loop 1 scope + mandatory stop-before-Loop-2 gate)
- **Scope Verified:** All 12 Sprint 2 Loop 1 issues (`DRG-1014`, `DRG-1013`, `DRG-1003`, `DRG-1004`, `DRG-1015`, `DRG-1016`, `DRG-1017`, `DRG-1018`, `DRG-1019`, `DRG-1020`, `DRG-1037`, `DRG-1021`)
- **Overall Gate Status at `109c01cf`:** **ACCEPTED / GREEN FOR STOP-BEFORE-LOOP-2 GATE** (subject to explicit Known Gaps & Disclosures in §6)

---

## 1. Executive Summary & 12-Issue Acceptance Matrix (`109c01cf`)

Every `path:line` citation below is grounded directly in `109c01cf` and programmatically verified (`0` missing files, `0` out-of-range lines, `0` content mismatches).

| # | Linear Issue | Title / Scope | Wave / Task | Verified Code & Doc Grounding (`path:line` on `109c01cf`) | Disposition |
|---|---|---|---|---|---|
| 1 | **`DRG-1014`** | Restore full Docker-backed integration baseline (`#1366`) | `W27.3`, `W30.1` | `docs/plans/drg-1014-docker-integration-baseline-verification.md:10-39`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/asset/AssetLifecycleScheduleIntegrationTest.java:81,99` (latest CAM Flyway version updated to `"1.42"` after `V1_41` + `V1_42`) | **VERIFIED** (`199/199` Docker PG16 ITs PASS across 6 services; CAM `18/18` IT classes `118/118`) |
| 2 | **`DRG-1013`** | Audit merge controls and release containment | `W27.3` (+ rework) | `docs/plans/drg-1013-merge-controls-and-containment-audit.md:14-107` (live ruleset `15678208`, `.github/CODEOWNERS`, committed hold matrix, non-`CASCADE` rollback inventory, owner-only remediation backlog; read-only, zero `.github/**` or `application*.yml` edits) | **VERIFIED** (read-only containment audit; `52/52` rollback scripts non-`CASCADE` at `109c01cf`) |
| 3 | **`DRG-1003`** | `[Deal desk #2]` Don't mark a quote approved while another matrix step is pending | `W28.3` | `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalService.java:232,582-610` (`hasOpenSibling` + `sameApprovalScope` guarding `quoteVersion` and `pricingFingerprint`); `backend/services/quote-service/src/test/java/com/opencrm/quote/approval/ApprovalMatrixGatingTest.java:35,53-103` | **VERIFIED** (`quote-service` `1,025` unit + `29/29` PG16 ITs PASS; `approval-routing` `289` unit + `4/4` PG16 ITs PASS) |
| 4 | **`DRG-1004`** | `[Deal desk #1]` Make Submit for Approval open a server-derived approval row | `W28.3`, `W29.2` | **Backend:** `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalSubmitRequest.java:18-25` (nullable `tier`, `expectedVersion`), `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalService.java:115-179` (server-derived tier, fail-closed `CFO`), `backend/services/quote-service/src/test/java/com/opencrm/quote/approval/QuoteApprovalSubmitSecurityTest.java:128`. **Frontend (ADR-013 BFF-only):** `frontend/libs/cpq/quotes/src/lib/quote.service.ts:194-207`, `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/approval/wizard-approval.adapter.ts:100-103`, `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/pricing/wizard-pricing.adapter.ts:493-496`, `frontend/libs/cpq/quotes/src/lib/quotes-detail/quotes-detail.component.ts:1338-1341` | **VERIFIED** (`cpq-quotes` `443/443` Vitest PASS, zero direct `/api/v1/approvals/**` writes, zero client tier) |
| 5 | **`DRG-1015`** | Secure Loop 4 ownership and migration authorization | `W28.1` | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/visibility/ContractVisibilityService.java:52-87,129-145,269` (`READ_ONLY_FORBIDDEN`, `TENANT_MISMATCH`, audited Admin break-glass reason); `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/workqueue/LifecycleWorkQueueService.java:47,103-143` (`ASSIGNMENT_FORBIDDEN`, owner/Admin break-glass reason); `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/migrationphase/MigrationPhaseManifestService.java:42,112,152-163,292` (`MANIFEST_UNAPPROVED`, `isValidOwnerApprovalActor`) | **VERIFIED** (CAM `963` unit + `VisibilityAndWorkQueueIntegrationTest` `5/5` + `MigrationPhaseManifestIntegrationTest` PASS) |
| 6 | **`DRG-1016`** | Correct Loop 4 licence surrender and scratch renewal pricing | `W28.1`, `W28.3` | **CAM surrender:** `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/surrender/PerpetualLicenceSurrenderService.java:73,140-167,272,337-353` (authoritative UTC server clock enforcing `notBefore = entitlementEndDate`, rejecting caller-supplied premature dates with `REVOCATION_BEFORE_NOT_BEFORE`). **Quote scratch renewal:** `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/QuoteContinuationPolicy.java:17-19` (`ordinaryLinePricing`), `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/QuoteContinuationService.java:579,780` (`validateStartFromScratchQuote`), `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/QuoteService.java:729-755` (routes `START_FROM_SCRATCH` renewals through ordinary line pricing instead of `applyPartialOnly`) | **VERIFIED** (`PerpetualLicenceSurrenderIntegrationTest` `3/3` + `RenewalCreationModeTest` + `quote-service` `1,025` unit PASS) |
| 7 | **`DRG-1017`** | Correct Loop 4 transaction replay and fulfilment concurrency | `W28.1`, `W28.2` | **CAM surrender:** `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/surrender/PerpetualLicenceSurrenderService.java:126,171-182` (`PROPAGATION_REQUIRES_NEW` write + fresh read-only recovery on `DataIntegrityViolationException`). **CAM fulfilment:** `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/fulfilment/FulfillmentDecompositionService.java:93,126,226` (`pg_advisory_xact_lock` + `PROPAGATION_REQUIRES_NEW` conflict recovery). **Pricing snapshot:** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/decision/CommercialDecisionSnapshotService.java:182,199` (`REQUIRES_NEW` recovery outside aborted PG tx) | **VERIFIED** (`FulfillmentDecompositionIntegrationTest` `3/3` + `PerpetualLicenceSurrenderIntegrationTest` `3/3` + `CommercialDecisionSnapshotIntegrationTest` `4/4` PASS) |
| 8 | **`DRG-1018`** | Remediate merged Q2R saga and renewal aggregation defects (`GH #1340`) | `W27.1`, `W27.2` | **Order-service Q2R saga (`V1_4`):** `backend/services/order-service/src/main/resources/db/migration/V1_4__q2r_saga_stabilization.sql:15,22,43` (`retry_ready_at`, `order_cancellation_fences`, `saga_held_replies`) + non-`CASCADE` rollback `backend/services/order-service/src/main/resources/db/rollback/V1_4__revert_q2r_saga_stabilization.sql:6-9`; `backend/services/order-service/src/main/java/com/opencrm/order/service/SubmitOrderCommandHandler.java:115-117,137-139,253`; `backend/services/order-service/src/main/java/com/opencrm/order/service/CancelOrderCommandHandler.java:124-130,155`; `backend/services/order-service/src/main/java/com/opencrm/order/saga/engine/QuoteToRevenueSagaEngine.java:108-110,233-239,339,358,422,493`. **CAM renewal aggregation:** `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/renewal/RenewalOpportunityService.java:231,305,367-393` (per-line uplift resolution & aggregation) | **VERIFIED** (`order-service` `49` unit + `33/33` PG16 ITs incl. `Q2rSagaFaultInjectionIntegrationTest` `16/16`; CAM `963` unit + `118/118` ITs PASS) |
| 9 | **`DRG-1019`** | Remediate merged metering and snapshot integrity defects | `W27.2` | **Usage ingestion & digest:** `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/ingestion/UsageIngestionService.java:187-203,231-260` (canonical `unitOfMeasure` guard `UNIT_OF_MEASURE_MISMATCH`, `REQUIRES_NEW` idempotency recovery, `lateArrival` + unit in digest); `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/ingestion/UsagePayloadDigest.java:17,65-67` (length-prefixed `v2` canonical encoding). **Supersession & snapshot scope (`V1_41`):** `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/provenance/MeterProvenanceAndSnapshotService.java:55-56,113-116,140,159,235,258-259,504-507` (`READING_ALREADY_CORRECTED`, `READING_OUT_OF_SCOPE`); `backend/services/contract-asset-management/src/main/resources/db/migration/V1_41__enforce_single_usage_supersession.sql:3-5` + non-`CASCADE` rollback `backend/services/contract-asset-management/src/main/resources/db/rollback/V1_41__revert_single_usage_supersession.sql:4` | **VERIFIED** (`UsageIntegrityAndV141RollbackIntegrationTest` `3/3` + CAM `963` unit + `118/118` PG16 ITs PASS) |
| 10 | **`DRG-1020`** | Remediate merged amendment and renewal pricing defects | `W28.2`, `W29.1`, `W29.3`, `W30.2` | **Pricing & Pricebook:** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:47-48,145-161` (`PRICEBOOK_REGION_MISMATCH`, `PRICEBOOK_INACTIVE`); `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalUpliftResolver.java:148-162` (exit-net bounds fail-closed `UNRESOLVED_BASIS`); `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RestPriceBookAsOfClient.java:89,137-139`; `backend/services/pricebook-service/src/main/java/com/opencrm/pricebook/internal/PriceBookAsOfResolutionService.java:31,54-56`; `backend/services/pricebook-service/src/main/java/com/opencrm/pricebook/internal/ResolveAsOfResponse.java:19-20`. **CAM (`V1_42`):** `backend/services/contract-asset-management/src/main/resources/db/migration/V1_42__allow_null_unit_for_none_target_lines.sql:8-14` + non-`CASCADE` rollback `backend/services/contract-asset-management/src/main/resources/db/rollback/V1_42__revert_allow_null_unit_for_none_target_lines.sql:8-10`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/AmendmentWorkflow.java:339,350,398,628,677-685`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/JdbcDocumentApplyGateway.java:144-153`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/AmendmentController.java:41-46`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/AmendmentDocumentService.java:33-34`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/dto/SubscriptionDto.java:25`. **Frontend (`cpq-contracts` + `shared-models`):** `frontend/libs/cpq/contracts/src/lib/contract-detail/contract-detail.component.ts:22,41-58,196-199,246-252`; `frontend/libs/cpq/contracts/src/lib/amendments/lifecycle-amendment.service.ts:102-144`; `frontend/libs/cpq/contracts/src/lib/amendments/start-amendment/start-amendment.component.ts:43,393,436-457,482-517,574`; `frontend/libs/shared/models/src/lib/subscription.model.ts:46`; `frontend/libs/shared/models/src/lib/backend-fe-contract-parity.spec.ts:375,435` | **VERIFIED** (`pricing-service` `1,044` unit + `12/12` ITs; `pricebook-service` `196` unit; CAM `AmendmentDocumentWorkflowIntegrationTest` `30/30` + `DocumentApplyIntegrationTest` `32/32`; `cpq-contracts` `62/62`; `shared-models` `36/36` incl. `backend-fe-contract-parity.spec.ts` `7/7`) |
| 11 | **`DRG-1037`** | Test cross-tenant service-token `404` on `quote-service` amendment endpoints | `W28.3` | `backend/services/quote-service/src/test/java/com/opencrm/quote/approval/AmendmentCrossTenantServiceTokenSecurityTest.java:62-72,159-203` (proves cross-tenant `Internal.Invoke` token gets HTTP `404` on amendment quote-read and amendment approval endpoints; missing-tenant/internal-only fails closed) | **VERIFIED** (`quote-service` `1,025` unit PASS) |
| 12 | **`DRG-1021`** | Revalidate Loop 5 and integrated release candidate (`#1367`) | `W30.1`–`W30.3` | This report (`docs/plans/sprint-02-loop-01-acceptance-verification.md`), Wave 30 integrated release-candidate gates at `109c01cf` (§3 below), plus Loop 5 ramp & blocked-unit recovery verification preserved (`RampSchedulePersistenceIntegrationTest` `16/16` + `DocumentApplyIntegrationTest` `32/32` PASS) | **VERIFIED** (full reactor unit `6,601`, PG16 ITs `199/199`, Nx FE `21/21` GREEN) |

---

## 2. Complete Wave 27–30 Commit Ledger (`42e97690..109c01cf`)

All 12 non-merge worker commits across Waves 27–30 integrated cleanly onto `109c01cf` (`112 files changed, +6,394 / -422`):

| Wave / Task | Worker | Commit SHA | Issue(s) | Commit Subject |
|---|---|---|---|---|
| `W27.1` | `w01` | `998ad1b2` | `DRG-1018` | `fix(order-service): resolve 5 Q2R saga and command handler defects (DRG-1018)` |
| `W27.2` | `w02` | `168ed358` | `DRG-1018`, `DRG-1019` | `fix(contract-asset-management): enforce metering/snapshot integrity (DRG-1019) and per-line renewal uplift (DRG-1018) (W27.2)` |
| `W27.3` | `w03` | `bfe9a661` | `DRG-1013`, `DRG-1014` | `docs(sprint-02): add DRG-1013 merge controls audit and DRG-1014 PG16 baseline verification (W27.3)` |
| `W27.3` (rework) | `w03` | `02d69d4e` | `DRG-1013` | `docs(sprint-02): fix DRG-1013 rollback inventory to 49/49 non-CASCADE (0 executable CASCADE)` |
| `W28.1` | `w01` | `b1638657` | `DRG-1015`, `DRG-1016`, `DRG-1017` | `fix(cam): harden visibility/workqueue/migrationphase auth and surrender/fulfilment concurrency (DRG-1015, DRG-1016, DRG-1017)` |
| `W28.2` | `w02` | `23d330fb` | `DRG-1017`, `DRG-1020` | `fix(pricing): recover snapshot idempotency races in REQUIRES_NEW and enforce exit-net bounds & pricebook validation (DRG-1017, DRG-1020)` |
| `W28.3` | `w03` | `bf155c67` | `DRG-1003`, `DRG-1004`, `DRG-1016`, `DRG-1037` | `fix(quote-service): resolve DRG-1003 matrix gating scope, DRG-1004 server-derived tier, DRG-1016 scratch renewal pricing, and DRG-1037 cross-tenant 404 test (W28.3)` |
| `W29.1` | `w01` | `cea51f74` | `DRG-1020` | `fix(cam,pricebook): preserve NONE amendment lines, add contract amendments list & subscription contractId, and enforce pricebook as-of region/status parity (DRG-1020)` |
| `W29.2` | `w02` | `bc81b0db` | `DRG-1004` | `feat(cpq-quotes): wire Submit for Approval to server-derived POST /api/v1/quotes/{id}/approvals (DRG-1004)` |
| `W29.3` | `w03` | `261690b0` | `DRG-1020` | `fix(cpq-contracts): resolve CAM contract UUID, align listByContract unwrapping, and preserve changeLineRef on retries (DRG-1020)` |
| `W30.1` | `w01` | `950f79d5` | `DRG-1014` | `test(cam): update AssetLifecycleScheduleIntegrationTest latest Flyway version to 1.42 (DRG-1014)` |
| `W30.2` | `w02` | `0e3e4016` | `DRG-1020` | `fix(shared-models): add optional nullable contractId to SubscriptionDto for CAM contract parity (DRG-1020)` |

---

## 3. Verified Wave 30 Integrated Release-Candidate Gate Results (`109c01cf`)

### 3.1 Flyway Ordering & Rollback Verification (`scripts/ci/check-flyway-order.sh`)
- **Result:** `Flyway order check OK against origin/main`.
- **Three Additive Migrations Landed in Sprint 2 Loop 1 (each paired with a non-`CASCADE` manual rollback and `.target(...)` Docker PG16 IT):**
  1. `backend/services/order-service/src/main/resources/db/migration/V1_4__q2r_saga_stabilization.sql:15,22,43` ↔ `backend/services/order-service/src/main/resources/db/rollback/V1_4__revert_q2r_saga_stabilization.sql:6-9`
  2. `backend/services/contract-asset-management/src/main/resources/db/migration/V1_41__enforce_single_usage_supersession.sql:3-5` ↔ `backend/services/contract-asset-management/src/main/resources/db/rollback/V1_41__revert_single_usage_supersession.sql:4`
  3. `backend/services/contract-asset-management/src/main/resources/db/migration/V1_42__allow_null_unit_for_none_target_lines.sql:8-14` ↔ `backend/services/contract-asset-management/src/main/resources/db/rollback/V1_42__revert_allow_null_unit_for_none_target_lines.sql:8-10`
- **Repository Rollback Hygiene at `109c01cf`:** **52 / 52** rollback scripts under `backend/**/src/main/resources/db/rollback/*.sql` are non-`CASCADE` (`0` executable `CASCADE` statements; expanded cleanly from `49/49` at `42e97690` with the 3 new Loop 1 rollback scripts).

### 3.2 Full 19/19 Maven Reactor Unit Suite (`scripts/ci/backend-unit.sh`)
- **Executed at `8ad0e37f`** (only 1 Docker IT test file `AssetLifecycleScheduleIntegrationTest.java` and 2 frontend `shared-models` TypeScript files changed afterward in `W30.1`/`W30.2`):
- **Aggregate Result:** **6,601 tests run, 0 failures, 0 errors, 2 pre-existing skipped (`pricebook-service`), 0 Testcontainers started.**
- **Per-Module Breakdown (19/19 reactor modules GREEN):**
  - `libs/common`: `422` (`EventContractFitnessTest` GREEN)
  - `libs/security`: `139` (`SecurityBaselineFitnessTest` GREEN)
  - `libs/rules-engine`: `55`
  - `libs/jev-decision`: `66`
  - `libs/audit`: `16`
  - `crm-service`: `725`
  - `gateway-service`: `191`
  - `pricing-service`: `1,044`
  - `pricebook-service`: `196` (`2` pre-existing skipped)
  - `product-service`: `460`
  - `quote-service`: `1,025`
  - `ai-service`: `500`
  - `configuration-engine`: `288`
  - `approval-routing`: `289`
  - `document-generation`: `139`
  - `contract-asset-management`: `963`
  - `authorization-service`: `34`
  - `order-service`: `49`

### 3.3 Docker PostgreSQL 16 Integration Suite Across 6 Affected Services (`8ad0e37f` / `ccead068`)
- **Aggregate Result:** **199 / 199 PASS (`0` failures, `0` errors, `0` skipped):**

| Backend Service | PG16 ITs Passed | Executed IT Classes & Counts |
|---|---:|---|
| `configuration-engine` | **3 / 3** | `ServiceSchemaIsolationIntegrationTest` (3) |
| `order-service` | **33 / 33** | `OrdersBaselineMigrationIntegrationTest` (4), `OrderServiceScaffoldIntegrationTest` (6), `SubmitOrderIntegrationTest` (7), `Q2rSagaFaultInjectionIntegrationTest` (16) |
| `contract-asset-management` | **118 / 118** | All 18 IT classes, including `AssetLifecycleScheduleIntegrationTest` (10/10 at `v1.42`), `UsageIntegrityAndV141RollbackIntegrationTest` (3/3), `AmendmentDocumentWorkflowIntegrationTest` (30/30), `DocumentApplyIntegrationTest` (32/32), `VisibilityAndWorkQueueIntegrationTest` (5/5), `PerpetualLicenceSurrenderIntegrationTest` (3/3), `FulfillmentDecompositionIntegrationTest` (3/3) |
| `pricing-service` | **12 / 12** | `CommercialDecisionSnapshotIntegrationTest` (4), `CalculationTraceIntegrationTest` (5), `PriceBookEntryRangeExclusionIntegrationTest` (3) |
| `quote-service` | **29 / 29** | `QuoteRouteIsolationIntegrationTest` (3), `QuoteMultiLineContinuationIntegrationTest` (3), `ApprovalProjectionJpaIntegrationTest` (5), `LifecycleChangeTriggerDatesIntegrationTest` (2), `RampSchedulePersistenceIntegrationTest` (16) |
| `approval-routing` | **4 / 4** | `ApprovalMatrixSubmissionIntegrationTest` (4) |
| **Total (6 Affected Services)** | **199 / 199** | **0 failures, 0 errors, 0 skipped** |

### 3.4 Full 21/21 Nx Frontend Workspace (`scripts/ci/frontend.sh` at `109c01cf`)
- **Aggregate Result:** **100% GREEN across all 21 Nx projects:**
  - `crm:build:production`: **1 / 1 PASS**
  - `lint`: **21 / 21 PASS**
  - `typecheck`: **21 / 21 PASS**
  - `test` (Vitest): **21 / 21 PASS**, including:
    - `cpq-quotes`: **443 / 443 PASS**
    - `cpq-contracts`: **62 / 62 PASS**
    - `shared-models`: **36 / 36 PASS** (including `backend-fe-contract-parity.spec.ts` **7 / 7 PASS**)

---

## 4. Standing Holds & Forbidden-Path Audit (`42e97690..109c01cf`)

- **Diff Scope:** `112 files changed, +6,394 / -422`.
- **Forbidden Paths Touched:** **`0`** — `DocumentApplyOrchestrator.java`, `gateway-service/**`, `backend/libs/**`, all `application*.yml` files, `.github/**`, `Jenkinsfile`, `docs/ci-contract.yaml`, `scripts/ci/**`, `frontend/proxy.conf.json`, and `frontend/package*.json` are **100% untouched** across `42e97690..109c01cf`.
- **Standing Runtime Holds Verified Untouched at `109c01cf`:**

| Standing Hold / Invariant | Committed State (`109c01cf`) | Verified Citation (`path:line` on `109c01cf`) | Status |
|---|---|---|---|
| `approvals.legacy-local-read-enabled` (ADR-005 dual-read hold) | **`true`** | `backend/services/quote-service/src/main/resources/application.yml:95`; `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalService.java:65` | **HELD / SAFE** |
| `opencrm.saga.enabled` (Q2R saga listener/sweeper) | **`false`** | `backend/services/order-service/src/main/resources/application.yml:37-38` | **HELD / OFF** |
| `opencrm.outbox.relay.enabled` (ADR-018 outbox relay) | **`false`** | `backend/libs/common/src/main/java/com/opencrm/common/event/OutboxProperties.java:14,25` | **HELD / OFF** |
| `opencrm.amendment.s4.enabled` & `#749` `AssetLifecycleReadiness` | **`false`** / **`false`** | `backend/services/contract-asset-management/src/main/resources/application.yml:86-88`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/AssetLifecycleReadiness.java:24,30-38` | **HELD / OFF** |
| `opencrm.amendment.routing.document-path-tenants` | **`""`** (empty) | `backend/services/contract-asset-management/src/main/resources/application.yml:90` | **HELD / EMPTY** |
| `opencrm.pricing.ramp.enabled` & `acv-version` & `line-rules.enabled` | **`false`** / **`legacy`** / **`false`** | `backend/services/pricing-service/src/main/resources/application.yml:108-117`; `backend/services/quote-service/src/main/resources/application.yml:121-122` | **HELD / SAFE** |
| `opencrm.crm.*.kafka.enabled` & `opencrm.crm.amendment-reforecast.enabled` | **`false`** / **`false`** | `backend/services/crm-service/src/main/resources/application.yml:140-146`; `backend/services/crm-service/src/main/java/com/opencrm/crm/reforecast/AmendmentReforecastService.java:40,69-73` | **HELD / OFF** |
| `opencrm.jev.*.enabled` (ADR-015 Jev advisory across services) | **`false`** (`transport: noop`) | `backend/libs/jev-decision/src/main/java/com/opencrm/jev/JevProperties.java:13,17,54`; `backend/services/quote-service/src/main/resources/application.yml:107-117` | **HELD / OFF** |
| ADR-013 BFF-only approval writes & Zero NgRx | **Enforced** | `frontend/libs/cpq/quotes/src/lib/quote.service.ts:194-199` (BFF `POST /api/v1/quotes/{id}/approvals` only; zero `/api/v1/approvals/**` writes; zero `@ngrx` in `cpq-quotes`/`cpq-contracts`/`shared-models`) | **HELD / ENFORCED** |

---

## 5. Loop 5 & Release-Candidate Revalidation Notes (`DRG-1021` / `#1367`)

- **Loop 5 Ramp & Blocked-Unit Recovery Stability:** All Loop 5 contracts landed before Sprint 2 remain intact on `109c01cf`:
  - `RampSchedulePersistenceIntegrationTest` (`quote-service`): **16 / 16 PASS** on Docker PostgreSQL 16 (while `opencrm.pricing.ramp.enabled=false` and `acv-version=legacy` remain held).
  - `DocumentApplyIntegrationTest` (`contract-asset-management`): **32 / 32 PASS** on Docker PostgreSQL 16 with `DocumentApplyOrchestrator.java` untouched and `#749` `AssetLifecycleReadiness` default `false`.
- **Cross-Service Contract Parity:** `W29.1` + `W29.3` + `W30.2` closed the `SubscriptionDto.contractId` UUID contract end-to-end across CAM (`SubscriptionDto.java:25`), shared frontend models (`subscription.model.ts:46`, `backend-fe-contract-parity.spec.ts:375,435`), and `cpq-contracts` (`contract-detail.component.ts:196-199,246-252`).

---

## 6. Honest Known Gaps & Disclosures

1. **Notion MCP Unavailable (`401 unauthorized`):** `notionApi` MCP returned `401 unauthorized` (`Authorization header must use the format "Bearer <token>"`) during Sprint 2 Loop 1; zero Notion pages were synced or fabricated.
2. **GitNexus `CRITICAL` Risk & Post-Merge Gate:** GitNexus `CRITICAL` upstream risk surfaced on `ApprovalService`, `PerpetualLicenceSurrenderService`, `CommercialDecisionSnapshotService`, `QuoteContinuationService`, and `AmendmentWorkflow` during pre-edit planning; **NOT waived** — full post-merge GitNexus `detect-changes` runs immediately after `W30.3` merges (isolated worker worktrees report `GITNEXUS_ABSENT`).
3. **Docker PG16 IT Service Coverage Boundary:** Docker PostgreSQL 16 integration tests covered all 6 affected/baseline backend services (`199/199` PASS); untouched sibling services (`crm-service`, `product-service`, `pricebook-service`, `ai-service`, `document-generation`, `authorization-service`, `gateway-service`) were verified via the full 19/19 Maven reactor unit suite (`6,601` run / `0` fail / `0` error / `2` pre-existing skipped), not Docker ITs.
4. **Headless Frontend Gate vs. Live Browser UAT:** Live browser UAT scripts (`uat-cdk-ux.mjs`, `uat-crm-smoke.mjs`, `uat-full.mjs`, `chaos-crm.mjs`, `uat-jev-local.mjs`) were not executed in this headless release-candidate gate; frontend changes were verified via `scripts/ci/frontend.sh` (`crm:build:production` + 21/21 lint/typecheck/Vitest).
5. **External GitHub Ruleset Governance Actions (`DRG-1013`):** Live GitHub ruleset `15678208` governance gaps documented in `docs/plans/drg-1013-merge-controls-and-containment-audit.md:14-48,100-107` (`required_approving_review_count: 0`, `required_review_thread_resolution: false`, `flyway-order` & Docker `Backend Integration` not yet required status checks) remain repository-admin actions outside git commits.
6. **Mandatory Stop-Before-Loop-2 Gate (`DEC-028`):** No PR has been pushed, no Linear mutations have been made, and Sprint 2 Loop 2 (`DRG-1036`, `DRG-1007`, `DRG-1006`, `DRG-1005`, `DRG-1025`, `DRG-1024`, `DRG-1022`, `DRG-573`, `DRG-571`, `DRG-576`, `DRG-584`, `DRG-507`) has **not** started pending explicit owner approval.
