# Loop 4 Landed Prerequisites Verification Report (`DRG-585`, `DRG-588`, `DRG-607`, `DRG-598` & 12 Brief Sign-Offs)

- **Date:** 2026-12-08
- **Base Integration SHA:** `2c60f7d9` (`2c60f7d9b2f8ea24b16246903be5536081476be7`, `factory/20261207-123040/integration`, cleanly rebased on `origin/main` `149391fe` + Loop 3)
- **Governance:** Owner `drg` sign-off (`2026-12-08 20:05 UTC` / `15:05 EST`) & `DEC-024` (Loop 4 / Wave 22 Task `W22.3`)
- **Scope:**
  1. Non-destructive additive `DEC-024` owner sign-off header blocks recorded across all **12** main Loop 4 decision briefs/specs under `docs/renewals-amendments/prereq/story-drg-{574,575,578,585,588,593,595,597,598,600,607,612}*.md` (preserving every existing line and Proposal/Draft header verbatim beneath it; `story-drg-575-arr-bridge-per-change-line-decision-frame.md` untouched).
  2. Live read-only verification of **`DRG-585`** (`V1_8__contract_header_backfill.sql` + `ContractHeaderBackfill.java` + `ContractHeaderBackfillIntegrationTest` `5/5 PASS`), **`DRG-588`** (Adopted `FQ1–FQ3` + adopted `FQ4–FQ10` Option A baseline defaults), and **`DRG-607`** (all **11/11** checklist cluster spec files + **3** additional specs under `docs/renewals-amendments/prereq/specs/`).
  3. Read-only Wave 22 `W22.3` delivery of **`DRG-598`** (`com.opencrm.contract.migrationphase.*`, 0 Flyway, 0 entity edits) matching all 3 `drg-598-*.json` spine-dependent fixtures on PostgreSQL 16 with zero DB writes.
  4. Standing runtime holds audit on `2c60f7d9`.
- **Base-SHA Honesty:** Every `path:line` citation below is programmatically verified against Base SHA **`2c60f7d9`** (`0` failures), with **zero** references to in-flight `W22.1` (`pricing-service` `V21` / `decision/**` / `arrbridge/**`) or `W22.2` (`quote-service` `RenewalCreationMode` / `crm-service` `reforecast/**`) sibling files.

---

## 1. Per-Issue Verification Matrix (`DRG-585`, `DRG-588`, `DRG-607`, `DRG-598` on `2c60f7d9`)

| Issue | Domain / Service | Loop 4 Disposition (`DEC-024`) | Status | Verified Baseline Evidence (`path:line` on `2c60f7d9`) | Live Executed Proof (`W22.3`) |
|---|---|---|---|---|---|
| **`DRG-585`** | S7 Contract header backfill (`contract-asset-management` `V1_8`) | **Verify-only** (brief signed off; `V1_8` & `ContractHeaderBackfill.java` 100% immutable; real-env run remains owner-gated under `M1–M8`) | **VERIFIED** | `backend/services/contract-asset-management/src/main/resources/db/migration/V1_8__contract_header_backfill.sql:1-37,39-276`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/ContractHeaderBackfill.java:15-73`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/ContractHeaderBackfillTest.java:13-28`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/ContractHeaderBackfillScriptTest.java:13-52`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/ContractHeaderBackfillIntegrationTest.java:30-381` | `ContractHeaderBackfillTest` + `ContractHeaderBackfillScriptTest` inside CAM unit suite (**903/903 PASS**) + Docker Postgres 16 `ContractHeaderBackfillIntegrationTest` (**5/5 PASS**) |
| **`DRG-588`** | CRM forecasting requirements maturity review (`docs/` policy frame) | **Verify-only** (brief/spec signed off; Adopted `FQ1–FQ3` preserved; `FQ4–FQ10` Option A baseline defaults adopted; zero CRM schema/flag edits) | **VERIFIED** | `docs/renewals-amendments/prereq/story-drg-588-crm-forecast-definitions-spec.md:51-86,89-191,198-215` (Adopted `FQ1–FQ3` at `:51-86`, `FQ4–FQ10` at `:89-191`, summary table `:198-207`, explicit holds `:209-215`) | Owner `drg` `DEC-024` sign-off header recorded non-destructively; definitions gate closed for `DRG-600` |
| **`DRG-607`** | Per-cluster dev-ready specs umbrella (`docs/renewals-amendments/prereq/specs/**`) | **Verify-only** (brief signed off; `OQ-607-1..10` & `OQ-607-IMPL` adopted; all 11 checklist specs verified present) | **VERIFIED** | `docs/renewals-amendments/prereq/story-drg-607-cluster-specs-decision-brief.md:31-47` + all **11/11** checklist specs and **3** additional specs enumerated in §2 below | Programmatic Python check confirming **11/11** checklist specs + **3** additional specs present on `2c60f7d9` (`0` missing) |
| **`DRG-598`** | In-flight contract migration phases (`contract-asset-management` `migrationphase/**`, 0 Flyway, 0 entity edits) | **Read-only implementation** (`W22.3`, adopting `OQ-598-*` defaults, zero `V1_8` backfill invocation) | **IMPLEMENTED & VERIFIED** | Fixtures verified on `2c60f7d9`: `docs/renewals-amendments/prereq/specs/fixtures/spine-dependent/drg-598-nearest-end-dates-first.json:1-45` (`AC-598-1`), `docs/renewals-amendments/prereq/specs/fixtures/spine-dependent/drg-598-unapproved-expansion-does-not-apply.json:1-28` (`AC-598-2`), `docs/renewals-amendments/prereq/specs/fixtures/spine-dependent/drg-598-unmigrated-stays-on-current-path.json:1-23` (`AC-598-3`); `subscriptions.tenant_id` at `backend/services/contract-asset-management/src/main/resources/db/migration/V1_18__subscription_tenant_id.sql:1-16`; delivered in `com.opencrm.contract.migrationphase.*` | CAM + `libs/security` + `libs/common` unit suites (**903** CAM + **138** Security + **421** Common PASS, incl. `MigrationPhaseManifestServiceTest` `5/5`, `MigrationPhaseAuthorizationTest` `2/2`, `SecurityBaselineFitnessTest` `18/18`, `EventContractFitnessTest`) + Docker Postgres 16 `MigrationPhaseManifestIntegrationTest` (**1/1 PASS**, zero-write proof across 5 tables) |

---

## 2. `DRG-607` Per-Cluster Specs Inventory (`2c60f7d9`)

All **11/11** checklist cluster specs referenced in `docs/renewals-amendments/prereq/story-drg-607-cluster-specs-decision-brief.md:33-43` plus the **3** additional non-checklist spec files under `docs/renewals-amendments/prereq/specs/` are verified present on `2c60f7d9`:

| # | Spec File (`path:line` on `2c60f7d9`) | Checklist Citation | H1 Title |
|---|---|---|---|
| 1 | `docs/renewals-amendments/prereq/specs/capacity-meters.md:1-285` | Checklist (`:33`) | Capacity meters and true-up: first-slice spec proposal |
| 2 | `docs/renewals-amendments/prereq/specs/conversions.md:1-137` | Checklist (`:34`) | On-prem to SaaS conversion: first-slice spec proposal |
| 3 | `docs/renewals-amendments/prereq/specs/lifecycle-intents.md:1-211` | Checklist (`:35`) | Lifecycle intents, change lines, and trigger dates: first-slice spec proposal |
| 4 | `docs/renewals-amendments/prereq/specs/maintenance.md:1-153` | Checklist (`:36`) | Perpetual licence and maintenance: first-slice spec proposal |
| 5 | `docs/renewals-amendments/prereq/specs/catalog-model.md:1-175` | Checklist (`:37`) | Catalogue relationships and lifecycle eligibility: first-slice spec proposal |
| 6 | `docs/renewals-amendments/prereq/specs/co-termination.md:1-132` | Checklist (`:38`) | Co-termination and agreement merge: first-slice spec proposal |
| 7 | `docs/renewals-amendments/prereq/specs/partial-apply.md:1-148` | Checklist (`:39`) | Partial application of mixed-line amendments: first-slice spec proposal |
| 8 | `docs/renewals-amendments/prereq/specs/arr-bridge.md:1-101` | Checklist (`:40`) | ARR bridge per change line: first-slice spec proposal |
| 9 | `docs/renewals-amendments/prereq/specs/ramp-amendments.md:1-202` | Checklist (`:41`) | Ramp amendments: first-slice spec proposal |
| 10 | `docs/renewals-amendments/prereq/specs/spine-dependent.md:1-1015` | Checklist (`:42`) | Spine-dependent cluster spec (proposal) |
| 11 | `docs/renewals-amendments/prereq/specs/renewal-automation.md:1-229` | Checklist (`:43`) | Renewal automation dev-ready spec (DRG-643) |
| 12 | `docs/renewals-amendments/prereq/specs/amendment-reforecast.md:1-186` | Non-checklist (cited `:47`) | Automatic CRM re-forecast on amendment save (DRG-600) |
| 13 | `docs/renewals-amendments/prereq/specs/apply-authorization.md:1-221` | Non-checklist (cited `:47`) | S4 per-role apply authorization |
| 14 | `docs/renewals-amendments/prereq/specs/renewal-escalators-locks.md:1-63` | Non-checklist (additional) | Renewal escalators and time-bounded price locks — AC spec (DRG-568) |

---

## 3. 12 Loop 4 Decision Brief Owner Sign-Off Inventory (`DEC-024`)

All **12** main Loop 4 brief/spec files carry non-destructive additive `DEC-024` owner `drg` (`2026-12-08 20:05 UTC` / `15:05 EST`) Accepted headers while preserving every historical Proposal/Draft header verbatim (`:1-10` verified on `2c60f7d9`):

| # | Issue | Brief / Spec Path (Verified on `2c60f7d9`) | Loop 4 Wave / Owner |
|---|---|---|---|
| 37 | `DRG-574` | `docs/renewals-amendments/prereq/story-drg-574-licence-surrender-decision-brief.md:1-10` | Wave 23 `w01` |
| 38 | `DRG-575` | `docs/renewals-amendments/prereq/story-drg-575-arr-bridge-decision-brief.md:1-10` | Wave 22 `w01` |
| 39 | `DRG-578` | `docs/renewals-amendments/prereq/story-drg-578-fulfilment-decompose-decision-brief.md:1-10` | Wave 23 `w02` |
| 40 | `DRG-585` | `docs/renewals-amendments/prereq/story-drg-585-s7-header-backfill-decision-brief.md:1-10` | Wave 22 `w03` (Verify-only) |
| 41 | `DRG-588` | `docs/renewals-amendments/prereq/story-drg-588-crm-forecast-definitions-spec.md:1-10` | Wave 22 `w03` (Verify-only) |
| 42 | `DRG-593` | `docs/renewals-amendments/prereq/story-drg-593-renewal-quote-creation-modes-decision-brief.md:1-10` | Wave 22 `w02` |
| 43 | `DRG-595` | `docs/renewals-amendments/prereq/story-drg-595-visibility-decision-brief.md:1-10` | Wave 23 `w03` |
| 44 | `DRG-597` | `docs/renewals-amendments/prereq/story-drg-597-work-queues-decision-brief.md:1-10` | Wave 23 `w03` |
| 45 | `DRG-598` | `docs/renewals-amendments/prereq/story-drg-598-migration-phases-decision-brief.md:1-10` | Wave 22 `w03` (Read-only impl) |
| 46 | `DRG-600` | `docs/renewals-amendments/prereq/story-drg-600-auto-reforecast-decision-brief.md:1-10` | Wave 22 `w02` |
| 47 | `DRG-607` | `docs/renewals-amendments/prereq/story-drg-607-cluster-specs-decision-brief.md:1-10` | Wave 22 `w03` (Verify-only) |
| 48 | `DRG-612` | `docs/renewals-amendments/prereq/story-drg-612-commercial-decision-audit-decision-brief.md:1-10` | Wave 22 `w01` |

---

## 4. Live Executed Maven & Fitness Verification Results (`W22.3`)

All Maven commands executed with `SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25`. **`mvnw install` was NOT executed.**

| # | Module & Scope | Exact Command | Result | Observed Surefire Counts |
|---|---|---|---|---|
| 1 | `libs/common`, `libs/security`, `contract-asset-management` (unit + ADR-016 + event-contract fitness) | `cd backend && SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl services/contract-asset-management,libs/security,libs/common` | **PASS** | **1,462/1,462** (`libs/common` `421` incl. `EventContractFitnessTest`, `libs/security` `138` incl. `SecurityBaselineFitnessTest` `18/18`, CAM `903` incl. `MigrationPhaseManifestServiceTest` `5/5`, `MigrationPhaseAuthorizationTest` `2/2`, `ContractHeaderBackfillTest`, `ContractHeaderBackfillScriptTest`; `0` fail, `0` err, `0` skip in 28.65 s) |
| 2 | `contract-asset-management` (Docker PostgreSQL 16 IT — `DRG-598` & `DRG-585`) | `cd backend && SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B test -pl services/contract-asset-management -Dgroups=integration -DexcludedGroups='' -Dtest='MigrationPhaseManifestIntegrationTest,ContractHeaderBackfillIntegrationTest'` | **PASS** | **6/6** on Docker PostgreSQL 16 (`MigrationPhaseManifestIntegrationTest` `1/1` proving `AC-598-1..3` + tenant isolation + 5-table zero-write invariance; `ContractHeaderBackfillIntegrationTest` `5/5` proving `V1_8` intact; `0` fail, `0` err, `0` skip) |

---

## 5. Standing Runtime Holds Verification (`2c60f7d9`)

All standing runtime feature flags and hold switches remain strictly default-off / untouched on `2c60f7d9`:

| Hold / Property | Committed Default on `2c60f7d9` | Exact Verified Citation (`2c60f7d9`) |
|---|---|---|
| `opencrm.crm.*.kafka.enabled` | **`false`** (both listeners) | `backend/services/crm-service/src/main/resources/application.yml:139-146`; `backend/services/crm-service/src/main/java/com/opencrm/crm/event/QuoteAcceptedKafkaListener.java:37`; `backend/services/crm-service/src/main/java/com/opencrm/crm/event/RenewalOpportunityKafkaListener.java:31` |
| `opencrm.saga.enabled` | **`false`** | `backend/services/order-service/src/main/resources/application.yml:37-38`; `backend/services/order-service/src/main/java/com/opencrm/order/saga/config/SagaProperties.java:21-25` |
| `opencrm.outbox.relay.enabled` | **`false`** (opt-in auto-config) | `backend/libs/common/src/main/java/com/opencrm/common/event/OutboxProperties.java:14,25`; `backend/libs/common/src/main/java/com/opencrm/common/event/OutboxRelayAutoConfiguration.java:45,50` |
| `opencrm.amendment.s4.enabled` | **`false`** | `backend/services/contract-asset-management/src/main/resources/application.yml:86-88`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/AssetLifecycleReadiness.java:24,37` |
| `opencrm.amendment.routing.document-path-tenants` | **`""`** (`LEGACY`) | `backend/services/contract-asset-management/src/main/resources/application.yml:89-90`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/event/AmendmentRoutingFlag.java:23,36` |
| `approvals.legacy-local-read-enabled` | **`true`** (dual-read hold) | `backend/services/quote-service/src/main/resources/application.yml:94-95`; `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalService.java:65` |
| `opencrm.pricing.ramp.enabled` | **`false`** | `backend/services/pricing-service/src/main/resources/application.yml:111-113`; `backend/services/quote-service/src/main/resources/application.yml:120-122`; `backend/services/quote-service/src/main/java/com/opencrm/quote/event/SubscriptionRenewalEligibleEventConsumer.java:42` |
| `opencrm.pricing.metrics.acv-version` | **`legacy`** | `backend/services/pricing-service/src/main/resources/application.yml:108-110`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/AcvVersionProperties.java:16-19` |
| CAM `V1_34` `auto_renew_enabled` / `auto_kickoff_enabled` | **`false` / `false`** | `backend/services/contract-asset-management/src/main/resources/db/migration/V1_34__add_amendment_modes_and_renewal_settings.sql:20-21`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/renewalsettings/ContractRenewalSettings.java:39-45` |
| `opencrm.jev.*.enabled` | **`false`** (all services) | `backend/libs/jev-decision/src/main/java/com/opencrm/jev/JevProperties.java:13,17,48-54`; `backend/services/crm-service/src/main/resources/application.yml:109-123`; `backend/services/quote-service/src/main/resources/application.yml:107-117`; `backend/services/approval-routing/src/main/resources/application.yml:72-82` |

---

## 6. Known Gaps & Tooling Disclosures

1. **GitNexus Absence (`GITNEXUS_ABSENT`):** `.gitnexus/` is absent in this isolated Factory-Live worker worktree (`ls -la .gitnexus` -> No such file or directory); static inspection, live Maven unit & Docker PostgreSQL 16 ITs, `SecurityBaselineFitnessTest`, `EventContractFitnessTest`, and programmatic `2c60f7d9` citation verification substituted.
2. **In-Flight Wave 22 Siblings:** `W22.1` (`DRG-612` / `DRG-575` in `pricing-service`) and `W22.2` (`DRG-593` in `quote-service` + `DRG-600` in `crm-service`) execute concurrently in sibling worktrees and are not cited here; full 19/19 reactor `backend-unit.sh` and combined PostgreSQL 16 ITs run at Wave 24 post-merge closure.
3. **Host Dev Stack Untouched:** `127.0.0.1:8081` and all other host servers/containers were left strictly untouched per `AGENTS.md`.
