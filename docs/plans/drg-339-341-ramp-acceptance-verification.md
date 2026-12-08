# DRG-339 / DRG-341 Ramp Acceptance Verification & DRG-933/934/935 Audit Report

- **Date:** 2026-12-08
- **Base Integration SHA:** `630bcbac` (`630bcbac5839e04644cf4701cba3cda3c2c1cfca`, synced to `origin/main` `577b34a7`)
- **Governance:** Owner `drg` sign-off (`2026-12-08 15:59 UTC` / `10:59 EST`) & `DEC-018` (Loop 1 / Wave 13 Task `W13.3`)
- **Scope:**
  1. Acceptance verification of already-landed flag-off **`DRG-339`** (R3 Ramp Schedule & Step Application) and **`DRG-341`** (R4 Hybrid Migration Ramp with Dual-Entitlement Window) on `630bcbac` with live read-only Maven unit and Docker PostgreSQL 16 Testcontainers IT runs.
  2. Standing runtime hold confirmation (`opencrm.pricing.ramp.enabled=false`, `opencrm.pricing.metrics.acv-version=legacy`, and all sibling holds).
  3. Read-only code/doc/fixture audit and surgical residual closure for **`DRG-933`** (`576d538e` / PR #1155), **`DRG-934`** (`dca851a0` / PR #1156), and **`DRG-935`** (`ba3405e2` / PR #1159 + `32cf0cab` / PR #1072).
  4. Owner `drg` sign-off recording (`DEC-018`) across all 6 Loop 1 briefs (`story-drg-339`, `341`, `536`, `537`, `548`, `556`).
- **Base-SHA Honesty:** All backend `file:line` citations and executed test results reflect `630bcbac` with **zero** `backend/**` or `frontend/**` modifications and **zero** references to in-flight `W13.1` / `W13.2` edits.

---

## 1. Executive Verdict

| Track | Status on `630bcbac` | Summary |
|---|---|---|
| **`DRG-339`** (R3 Ramp Schedule & Step Apply) | **VERIFIED (Flag-Off Complete; Rollout Gated on `DRG-614`)** | All R3 CAM/quote persistence, validator, scheduler, apply, and read-API artifacts verified with exact `file:line` evidence; **78/78** CAM tests (67 unit incl. `LegalReviewClassifierTest` + 11 Postgres 16 ITs) + **177/177** quote-service ramp/hybrid tests (151 unit + 26 Postgres 16 ITs) PASS. `OQ-339-1..15` owner sign-off recorded per `DEC-018`; zero new migrations; `opencrm.pricing.ramp.enabled=false` & `acv-version=legacy` preserved. |
| **`DRG-341`** (R4 Hybrid Migration Ramp) | **VERIFIED (Flag-Off Complete; Rollout Gated on `DRG-614`)** | All R4 pricing/catalog/quote hybrid migration policies, 30% capped first-period credit, 12-month window cap, mandatory `DEAL_DESK` governance floor, and catalog `V1_8` CHECK constraint verified; **77/77** pricing-service ramp/hybrid/governance unit tests + **8/8** `QuoteHybridMigrationTest` + **3/3** `HybridProductCatalogHttpTest` PASS. `OQ-341-1..14` owner sign-off recorded per `DEC-018`; zero dual-entitlement fulfilment writes; zero new migrations; ramp flag stays off. |
| **`DRG-933`** (`576d538e` / PR #1155) | **VERIFIED + 2 RESIDUAL DOC FIXES APPLIED** | Core `OQ-594-1` -> `594-F1-B` ruling landed across 14 files (`LegalReviewClassifierTest` 16/16 PASS). Audit uncovered 2 residual wording contradictions in `story-drg-594-legal-review-gate-decision-brief.md` (lines 85 & 103) and 1 stale cross-reference in `story-drg-560-approvals-revisions-decision-brief.md` (line 68); all 3 fixed surgically in `W13.3`. |
| **`DRG-934`** (`dca851a0` / PR #1156) | **VERIFIED CLEAN (1 CROSS-DOC REFERENCE UPDATED)** | `OQ-560-1` / `G1` Decided Option A (`CONTRACT_MODIFICATION` in existing `approval-routing`, no second engine) is internally 100% consistent across `story-drg-560`, `drg-443-carried-oq-560.md`, and `story-drg-560-594-governance-routing-decision-frame.md`. Updated stale `story-drg-594` cross-reference (`:85`) so both briefs agree that `G1` is Decided Option A. |
| **`DRG-935`** (`ba3405e2` / PR #1159 + `32cf0cab` / PR #1072) | **VERIFIED + 4 RESIDUAL DOC FIXES APPLIED** | All 9 `drg-594-*.json` fixtures (29 total: 21 Proposed, 8 Decided) match `specs/spine-dependent.md:13` and `LegalReviewClassifierTest` (16/16 PASS). Audit uncovered 4 stale carryover lines in `specs/spine-dependent.md` (`:183`, `:189`, `:207`, `:1013` from before 3->9 fixture expansion); all 4 fixed surgically in `W13.3`. Stale Javadoc on `LegalReviewClassifierTest.java:19` noted as read-only observation (no `backend/**` edit in `W13.3`). |

---

## 2. Live Read-Only Maven Verification Results (Base SHA `630bcbac`)

All commands ran read-only with `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25` (plus `SPRING_PROFILES_ACTIVE=test` for CAM). **`mvnw install` was NOT executed.**

| # | Module | Exact Read-Only Command | Result | Exact Surefire Counts |
|---|---|---|---|---|
| 1 | `contract-asset-management` (unit) | `SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl services/contract-asset-management -Dtest='LegalReviewClassifierTest,*Ramp*Test'` | **PASS** | **60/60** (`LegalReviewClassifierTest`: 16, `RampScheduleControllerTest`: 2, `SubscriptionRampJobTest`: 2, `RampScheduleServiceTest`: 7, `AcceptedRampValidatorTest`: 33; 0 fail, 0 err, 0 skip) |
| 2 | `contract-asset-management` (unit) | `SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl services/contract-asset-management -Dtest='SubscriptionRateApplyServiceTest'` | **PASS** | **7/7** (`SubscriptionRateApplyServiceTest`: 7; 0 fail, 0 err, 0 skip) |
| 3 | `contract-asset-management` (Docker PostgreSQL 16 IT) | `SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B test -pl services/contract-asset-management -Dgroups=integration -DexcludedGroups='' -Dtest='SubscriptionRatePersistenceIntegrationTest'` | **PASS** | **11/11** (`SubscriptionRatePersistenceIntegrationTest`: 11 in 12.98 s on Docker PostgreSQL 16; 0 fail, 0 err, 0 skip) |
| 4 | `pricing-service` (unit) | `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl services/pricing-service -Dtest='*Ramp*Test,*Hybrid*Test'` | **PASS** | **44/44** (`PricingRampEngineTest`: 13, `HybridMigrationPolicyTest`: 11, `HybridMigrationExecutionTest`: 20; 0 fail, 0 err, 0 skip) |
| 5 | `pricing-service` (unit) | `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl services/pricing-service -Dtest='PeriodGovernanceTest,MigrationCreditPolicyTest,MigrationWindowPropertiesTest'` | **PASS** | **33/33** (`PeriodGovernanceTest`: 24, `MigrationCreditPolicyTest`: 5, `MigrationWindowPropertiesTest`: 4; 0 fail, 0 err, 0 skip) |
| 6 | `quote-service` (unit) | `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl services/quote-service -Dtest='*Ramp*Test,*Hybrid*Test'` | **PASS** | **151/151** (all 15 unit test classes incl. `QuoteHybridMigrationTest` 8, `QuoteAcceptedRampSnapshotTest` 20, `QuoteServiceRampTest` 17, `RampEscalatorExpanderTest` 23, `RampExtensionSaveTest` 17, `RampPricingYamlTest` 1; 0 fail, 0 err, 0 skip) |
| 7 | `quote-service` (Docker PostgreSQL 16 IT) | `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B test -pl services/quote-service -Dgroups=integration -DexcludedGroups='' -Dtest='*Ramp*IntegrationTest'` | **PASS** | **26/26** (`RampHttpConcurrencyIntegrationTest`: 9, `RampCompoundingMigrationIntegrationTest`: 1, `RampSchedulePersistenceIntegrationTest`: 16 on Docker PostgreSQL 16; 0 fail, 0 err, 0 skip) |
| 8 | `product-service` (unit) | `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl services/product-service -Dtest='HybridProductCatalogHttpTest'` | **PASS** | **3/3** (`HybridProductCatalogHttpTest`: 3; 0 fail, 0 err, 0 skip) |

**Combined Executed Total:** **335 tests run, 0 failures, 0 errors, 0 skipped** (**298 unit + 37 Docker PostgreSQL 16 ITs** across 4 backend services).

---

## 3. `DRG-339` Verification Evidence (Ramp Schedule & Step Application)

Owner sign-off (`drg`, `2026-12-08 15:59 UTC`, `DEC-018`) adopting recommended `OQ-339-1..15` defaults is recorded in `docs/renewals-amendments/prereq/story-drg-339-ramp-apply-decision-brief.md:1-15`.

| Capability / AC Area | Landed Implementation (`630bcbac`) | Executed Test Proof |
|---|---|---|
| **CAM `V1_6` Rate Schedule & Idempotency Schema** | `backend/services/contract-asset-management/src/main/resources/db/migration/V1_6__subscription_rate_schedule.sql:2-81` (`subscriptions` `commercial_revision` / ERP claim columns `:2-4`; `subscription_rate_periods` + `uq_subscription_line_period` + `idx_rate_due` `:6-50`; `applied_quote_acceptances` digest ledger `:52-65`; `LEGACY_AGGREGATE` backfill `:70-81`) | `SubscriptionRatePersistenceIntegrationTest` (**11/11 PASS**, Postgres 16) |
| **Scheduled Step Application & `RampApplied` Event** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/scheduler/SubscriptionRampJob.java:19-63` (`@Scheduled` `:43-44`, overdue metric `opencrm.subscription.ramp.overdue.seconds` `:41`); `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/service/SubscriptionRateApplyService.java:40-78` (`applyDue` `:41`, `applyLocked` ACTIVE guard `:46-47`, `EventContractRegistry.RAMP_APPLIED_V1` `:55-59`, MRR/ARR recompute `:62-69`, ERP queue `:70-74`) | `SubscriptionRampJobTest` (**2/2 PASS**), `SubscriptionRateApplyServiceTest` (**7/7 PASS**) |
| **Accepted Quote Snapshot & Local Validation** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/event/QuoteAcceptedEventConsumer.java:67-107` (`@KafkaListener` + inbox dedupe `:70`); `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/service/AcceptedRampValidator.java:24-60` (local validation of `ONPREM_SUPPORT`, `HYBRID_MIGRATION_RAMP`, `SAAS_SEAT_*` without calling pricing); `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/AcceptedRampSnapshots.java:15-80` | `AcceptedRampValidatorTest` (**33/33 PASS**), `QuoteAcceptedRampSnapshotTest` (**20/20 PASS**) |
| **CAM Ramp Schedule Read API** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/controller/RampScheduleController.java:18-32` (`/api/v1/subscriptions/by-number/{number}/ramp-schedule`, `/internal/v1/...`, `/api/v1/subscriptions/{id}/ramp-schedule`); `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/service/RampScheduleService.java:35-57` | `RampScheduleControllerTest` (**2/2 PASS**), `RampScheduleServiceTest` (**7/7 PASS**) |
| **Quote-Service Ramp Persistence & Concurrency** | `backend/services/quote-service/src/main/resources/db/migration/V1_9__quote_ramp_steps.sql:4-44`; `backend/services/quote-service/src/main/resources/db/migration/V1_16__ramp_escalator_compounding.sql:1-3`; `backend/services/quote-service/src/main/java/com/opencrm/quote/ramp/RampScheduleController.java:15-44`; `backend/services/quote-service/src/main/java/com/opencrm/quote/ramp/RampScheduleGuard.java:19-100` | `quote-service` `*Ramp*Test` (**143/143** unit excl. 8 hybrid) + `*Ramp*IntegrationTest` (**26/26 PASS**, Postgres 16) |

---

## 4. `DRG-341` Verification Evidence (Hybrid Migration Ramp with Dual-Entitlement Window)

Owner sign-off (`drg`, `2026-12-08 15:59 UTC`, `DEC-018`) adopting recommended `OQ-341-1..14` defaults is recorded in `docs/renewals-amendments/prereq/story-drg-341-hybrid-ramp-decision-brief.md:1-15`. Zero dual-entitlement fulfilment writes and zero new Flyway migrations were introduced.

| Capability / AC Area | Landed Implementation (`630bcbac`) | Executed Test Proof |
|---|---|---|
| **Hybrid Pair Validation & Contiguous Overlap** | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ramp/migration/HybridMigrationPolicy.java:19-287` (`maxWindowMonths` 1..12 guard `:26-29`; `prepare` validates `ONPREM_SUPPORT` declining + `HYBRID_MIGRATION_RAMP` rising pairs and contiguous overlap `:45-116`) | `HybridMigrationPolicyTest` (**11/11 PASS**), `HybridMigrationExecutionTest` (**20/20 PASS**) |
| **One-Time First-Period Migration Credit (30% Capped)** | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ramp/migration/MigrationCreditPolicy.java:10-30` (30% of `bookValue` `:18`, capped by `grossLineTcv` and `firstGrossAmount` `:20`); `HybridMigrationPolicy.java:118-179` (`RAMP_MIGRATION_CREDIT` + `migrationCreditAudit`) | `MigrationCreditPolicyTest` (**5/5 PASS**), `HybridMigrationExecutionTest` (**20/20 PASS**) |
| **Dual-Entitlement Window Bounds (`1..12` Months)** | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ramp/migration/MigrationWindowProperties.java:16-20` (`opencrm.pricing.ramp.migration-window-months`, `@Min(1) @Max(12)`, default `12`) | `MigrationWindowPropertiesTest` (**4/4 PASS**) |
| **Mandatory `DEAL_DESK` Floor Governance** | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ramp/PeriodGovernance.java:41-49` (built-in `"Hybrid migration window"` rule -> `DEAL_DESK` + `RAMP_HYBRID_WINDOW`); `:68` (excludes placeholder `estimatedMarginPct` rules); `:131` (re-asserts `DEAL_DESK` floor after configured rules) | `PeriodGovernanceTest` (**24/24 PASS**) |
| **Catalog Product-Type Authority (`V1_8`)** | `backend/services/product-service/src/main/resources/db/migration/V1_8__allow_canonical_ramp_product_types.sql:4-13` (`chk_products_product_type` includes `'ONPREM_SUPPORT'`, `'HYBRID_MIGRATION_RAMP'`) | `HybridProductCatalogHttpTest` (**3/3 PASS**) |
| **Quote-Service Typed Hybrid Context & Snapshot** | `backend/services/quote-service/src/main/java/com/opencrm/quote/ramp/HybridMigrationContext.java:14-53` (`DECLINING`/`RISING`, `months` 1..12, `bookValue` declining-only, `QuoteAcceptedEvent.HybridMigrationSnapshot`); `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/AcceptedRampSnapshots.java:15-80` | `QuoteHybridMigrationTest` (**8/8 PASS**), `PricingRampEngineTest` (**13/13 PASS**) |

---

## 5. Standing Runtime Holds Confirmation (`630bcbac`)

All runtime feature and standing hold flags remain strictly default-off / untouched on `630bcbac` (zero `**/application*.yml` edits in `W13.3`):

| Flag / Hold | Verified Committed Default | Exact `630bcbac` Citation |
|---|---|---|
| `opencrm.pricing.ramp.enabled` | **`false`** (fails closed `422 RAMP_NOT_SUPPORTED`) | `backend/services/pricing-service/src/main/resources/application.yml:111-113`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ramp/RampPricingProperties.java:14-19`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/PricingExecutionService.java:322-327`; `backend/services/quote-service/src/main/resources/application.yml:120-122`; `backend/services/quote-service/src/main/java/com/opencrm/quote/ramp/RampPricingProperties.java:9-13` |
| `opencrm.pricing.metrics.acv-version` | **`legacy`** (startup refuses `ramp.enabled=true` unless `term-years`) | `backend/services/pricing-service/src/main/resources/application.yml:108-110`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/AcvVersionProperties.java:16-19`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ramp/RampPricingStartup.java:23-27` |
| `opencrm.subscription-ramp.enabled` | **`true`** *(via `@ConditionalOnProperty(..., matchIfMissing = true)`; CAM scheduler polling only, not GA pricing ramp)* | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/scheduler/SubscriptionRampJob.java:21` (not overridden in `backend/services/contract-asset-management/src/main/resources/application.yml:1-100`) |
| `opencrm.amendment.s4.enabled` & `document-path-tenants` | **`false`** / **`""`** | `backend/services/contract-asset-management/src/main/resources/application.yml:86-90`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/AssetLifecycleReadiness.java:24,37-38` |
| `opencrm.outbox.relay.enabled` | **`false`** (opt-in auto-config) | `backend/libs/common/src/main/java/com/opencrm/common/event/OutboxRelayAutoConfiguration.java:45,50` |
| `opencrm.jev.*.enabled` | **`false`** (global + every use case) | `backend/libs/jev-decision/src/main/java/com/opencrm/jev/JevProperties.java:13,17,54`; `backend/services/quote-service/src/main/resources/application.yml:107-108,116-117`; `backend/services/approval-routing/src/main/resources/application.yml:72-73,81-82`; `backend/services/crm-service/src/main/resources/application.yml:109-110,118-119,122-123` |
| `approvals.legacy-local-read-enabled` | **`true`** (`ADR-005` Proposed hold) | `backend/services/quote-service/src/main/resources/application.yml:94-95`; `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalService.java:65` |
| `opencrm.saga.enabled` / CRM Kafka flags | **`false`** | `backend/services/order-service/src/main/resources/application.yml:38`; `backend/services/crm-service/src/main/resources/application.yml:141,146` |

---

## 6. Read-Only Audit Verdict for `DRG-933`, `DRG-934`, `DRG-935`

### 6.1 Landed Commit Inventory on `630bcbac`
- **`DRG-933`** (`576d538e`, PR #1155, 14 files): Recorded `OQ-594-1` / `594-F1` at option **B** (`594-F1-B`, Decision ruling 7:15 PM CT Nov 23, 2026) across `LegalReviewClassifier.java`, `LegalReviewClassifierTest.java`, 7 `drg-594-*.json` fixtures, `mid-term-amendment-policy-spec.md`, `cluster-a-amendment-modes-and-policy-decision-frame.md`, `specs/spine-dependent.md`, `story-drg-560-594-governance-routing-decision-frame.md`, and `story-drg-594-legal-review-gate-decision-brief.md`.
- **`DRG-934`** (`dca851a0`, PR #1156, 3 files): Recorded `OQ-560-1` / `G1` as **Decided, Option A** (`CONTRACT_MODIFICATION` in existing `approval-routing`, no second engine, rejects `InApproval`/`supersedesChangeId`) across `drg-443-carried-oq-560.md:5,11`, `story-drg-560-594-governance-routing-decision-frame.md:60,98,137,170`, and `story-drg-560-approvals-revisions-decision-brief.md:7,60,84,86,90,101,111-118,221`.
- **`DRG-935`** (`ba3405e2`, PR #1159, 3 files + `32cf0cab`, PR #1072, 18 files): Retargeted `AC-594-1` to `594-F1-B` + `status: "Decided"`, reconciled `specs/spine-dependent.md:13` counts (29 total JSON fixtures under `docs/renewals-amendments/prereq/specs/fixtures/spine-dependent/`: **21 `"Proposed"`**, **8 `"Decided"`**), and added `sameProductUpdateWithPriceAndTermHeaderEditsSkipsLegalReview` in `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/LegalReviewClassifierTest.java:94-100`. `LegalReviewClassifierTest` executed live on `630bcbac`: **16/16 PASS** (`0.061 s`).

### 6.2 Verified Residual Discrepancies & Surgical `W13.3` Disposition

| File | Verified Residual Found on `630bcbac` | `W13.3` Action |
|---|---|---|
| `docs/renewals-amendments/prereq/story-drg-594-legal-review-gate-decision-brief.md:85` | Still stated `G1/G2 ... stay Proposed` after `DRG-934` (`dca851a0`) decided `G1` as Option A. | **Fixed in `W13.3`** (added `DRG-934` exception for `G1 / OQ-560-1`). |
| `docs/renewals-amendments/prereq/story-drg-594-legal-review-gate-decision-brief.md:103` | Blanket sentence `Every row below is Proposed, unaccepted, owner decision required` contradicted `:107` and `:115` (`OQ-594-1` closed on option B). | **Fixed in `W13.3`** (added explicit `except OQ-594-1` clause matching `:115`). |
| `docs/renewals-amendments/prereq/story-drg-560-approvals-revisions-decision-brief.md:68` | Cross-reference listed `Add/Remove-as-seats` among still-open `OQ-594-*` forks after `DRG-933` (`576d538e`) closed `OQ-594-1` at `594-F1-B`. | **Fixed in `W13.3`** (noted `DRG-933` exception for `OQ-594-1` while keeping remaining `OQ-594-*` Proposed). |
| `docs/renewals-amendments/prereq/specs/spine-dependent.md:183` | Carryover line read `These three fixtures send no override.` despite 9 fixtures (`AC-594-1`..`AC-594-9`) at `:170-178`. | **Fixed in `W13.3`** (`These nine fixtures send no override.`). |
| `docs/renewals-amendments/prereq/specs/spine-dependent.md:189` | Claimed `approval_row_written` and `approval_type_written` `both stay empty on every fixture in this section`, whereas `AC-594-1`..`AC-594-5` assert `false`/`null`, `AC-594-6`..`AC-594-7` assert `approval_row_written: false` only, and `AC-594-8`..`AC-594-9` omit both fields. | **Fixed in `W13.3`** (accurately reflects all 9 fixture JSON payloads). |
| `docs/renewals-amendments/prereq/specs/spine-dependent.md:207` | Read `` AC-594-1 expects `error_code` null. `` omitting `AC-594-4` (`drg-594-existing-saas-sku-add-skips-legal-review.json:23`) and `AC-594-5` (`drg-594-existing-saas-sku-remove-skips-legal-review.json:23`). | **Fixed in `W13.3`** (`AC-594-1, AC-594-4, and AC-594-5 expect error_code null.`). |
| `docs/renewals-amendments/prereq/specs/spine-dependent.md:1013` | Blanket footer claim `Every default above is Status: Proposed` contradicted `594-F1` at `:233-235` (`Status: Recorded at option B`). | **Fixed in `W13.3`** (added `except 594-F1` clause). |
| `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/LegalReviewClassifierTest.java:19` | Stale RED-phase Javadoc: `These tests are red until the server-side classifier exists.` (`LegalReviewClassifier` is landed and passing 16/16). | **Documented only (NO EDIT)** — `backend/**` is strictly outside `W13.3` owned paths. |

---

## 7. Known Gaps & Disclosures
1. **Rollout Enablement Remains Held (`DRG-614`):** `opencrm.pricing.ramp.enabled` stays **`false`** and `opencrm.pricing.metrics.acv-version` stays **`legacy`** per `DEC-018` and owner `drg` sign-off (`2026-12-08 15:59 UTC`). Non-prod / GA activation, live multi-service soak, rollback fault injection, and finance ACV reconciliation remain gated on `DRG-614`.
2. **Scope of Maven Runs:** Executed targeted read-only unit and Docker PostgreSQL 16 IT suites covering `DRG-339`, `DRG-341`, and `DRG-933`/`934`/`935` (**335/335 PASS** across CAM, `pricing-service`, `quote-service`, and `product-service`). Full 19-module reactor `backend-unit.sh` and frontend CI were not run in `W13.3` (docs-only worker).
3. **GitNexus Absence:** `.gitnexus/` is absent in this isolated Factory-Live worktree; static file inspection, line-by-line citation verification, and live Maven execution substituted.
