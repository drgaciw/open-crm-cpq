# Loop 3 Landed Prerequisites Verification Report (`DRG-542`, `DRG-552`, `DRG-553`, & 12 Brief Sign-Offs)

- **Date:** 2026-12-08
- **Base Integration SHA:** `80adf145` (`80adf145f449baf95b799d37c5aef888c695987c`, `factory/20261207-123040/integration`, post-PR #1342 & PR #1343)
- **Governance:** Owner `drg` sign-off (`2026-12-08 18:32 UTC` / `13:32 EST`) & `DEC-022` (Loop 3 / Wave 19 Task `W19.3`)
- **Scope:**
  1. Non-destructive additive `DEC-022` owner sign-off header blocks recorded across all **12** Loop 3 decision briefs under `docs/renewals-amendments/prereq/story-drg-{542,550,551,552,553,554,559,560,565,566,570,572}*decision-brief.md` (preserving every brief's historical Wave-2 Proposal header verbatim).
  2. Live read-only verification of **`DRG-542`** (Accepted proration ADR D-01/D-02, sole `QuoteContinuationPolicy.plan` day-stub formula, `amendment-proration.drl` removal, `V9` immutability — **ZERO** edits to `pricing-service`, `V9`, or `*.drl`).
  3. Targeted Wave 19 `W19.3` gap-fill closure (0 Flyway) for **`DRG-552`** and **`DRG-553`** strictly inside `quote-service/lifecycle/**`, verified with live Maven unit & Docker PostgreSQL 16 integration tests (`ddl-auto=validate` against real `V1_14`..`V1_29` Flyway migrations).
  4. Standing runtime holds audit on `80adf145`.
- **Base-SHA Honesty:** Every `path:line` citation below is programmatically verified against Base SHA **`80adf145`** (`0` failures), with **zero** references to in-flight `W19.1` (`contract-asset-management` `V1_35` / `usage/provenance/**` / `ApplicationUnitDependencyOrderer`) or `W19.2` (`pricing-service/amendment/**` / `approval-routing/amendment/**`) sibling files.

---

## 1. Per-Issue Verification Matrix (`DRG-542`, `DRG-552`, `DRG-553` on `80adf145`)

| Issue | Domain / Service | Loop 3 Disposition (`DEC-022`) | Status | Verified Baseline Evidence (`path:line` on `80adf145`) | Live Executed Proof (`W19.3`) |
|---|---|---|---|---|---|
| **`DRG-542`** | Amendment proration vs continuation formula (`quote-service` + `pricing-service` + `libs/rules-engine`) | **Verify-only** (brief signed off; `OQ-542-10` forbids a second calculator or reviving `rule-007`; ZERO edits to `pricing-service` / `*.drl` / `V9`) | **VERIFIED** | `docs/renewals-amendments/prereq/adr-amendment-proration-formula.md:3-6,25-39,82-104`; `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/QuoteContinuationPolicy.java:261-277,354-453,465`; `backend/services/quote-service/src/test/java/com/opencrm/quote/quote/QuoteContinuationPolicyTest.java:1-100`; `backend/services/pricing-service/src/main/resources/db/migration/V9__disable_unedited_system_amendment_proration.sql:24-48`; `backend/libs/rules-engine/src/test/java/com/opencrm/rules/drools/PricingDrlCorpusCompileTest.java:26-28,36-50,54-114` (`amendment-proration.drl` confirmed absent across worktree) | `QuoteContinuationPolicyTest` (**10/10 PASS**) + `PricingDrlCorpusCompileTest` (**14/14 PASS** in `libs/rules-engine`) + `V9` SHA-256 `83897cab5132f25d2d865a920c3b2fe386b07b979e0224101045b4dd94872d07` immutable (`0` diff lines) |
| **`DRG-552`** | ChangeLine action codes, quantity semantics & business categories (`quote-service/lifecycle/**`, 0 Flyway) | **Landed core + targeted `W19.3` gap-fill** (brief signed off) | **GAP CLOSED & VERIFIED** | Baseline `80adf145` gaps confirmed at `backend/services/quote-service/src/main/java/com/opencrm/quote/lifecycle/LifecycleChangeService.java:48-50,288-305,338-346` (`category(...)` assigned `UPSELL` for `UPDATE` with `delta == 0`; `prepareLines(...)` checked `start + delta == end` only for `DELTA`); closed in `W19.3` on `LifecycleChangeService.java` (`TERMS_AND_CONDITIONS` on `UPDATE` `delta == 0`, `start + delta == end` enforced for BOTH `DELTA` and `ABSOLUTE`, `REPLACE` rejected, `ACTION_NOT_SUPPORTED_IN_SLICE` intact) | `quote-service` full unit suite (**996/996 PASS**, incl. new `LifecycleChangeSemanticsAndDatesTest` **4/4**) + Docker Postgres 16 `LifecycleChangeTriggerDatesIntegrationTest` (**2/2 PASS**) |
| **`DRG-553`** | Trigger dates & backdating guard (`quote-service/lifecycle/**`, 0 Flyway — maps existing `V1_14` columns) | **Landed schema + targeted `W19.3` mapping & guard** (brief signed off) | **GAP CLOSED & VERIFIED** | Existing `V1_14` columns at `backend/services/quote-service/src/main/resources/db/migration/V1_14__lifecycle_changes.sql:28-32` (`action_date`, `contract_effective_date`, `service_activation_date`, `customer_acceptance_date`, `backdating_reason_code`); unmapped on `80adf145` in `backend/services/quote-service/src/main/java/com/opencrm/quote/lifecycle/LifecycleChange.java:69-74`, `backend/services/quote-service/src/main/java/com/opencrm/quote/lifecycle/CreateLifecycleChangeRequest.java:37-42`, `backend/services/quote-service/src/main/java/com/opencrm/quote/lifecycle/LifecycleChangeResponse.java:24-26`; closed in `W19.3` with derived `entitlementEffectiveDate = serviceActivationDate ?? contractEffectiveDate` and fail-closed HTTP `422 BACKDATING_REASON_REQUIRED` when `contractEffectiveDate < actionDate`; untouched `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/QuoteContinuationRequest.java:31` (`A7`) & `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/DocumentApplyPeriods.java:57,97,108` (`START_DATE_MISSING`, `A10`) | `quote-service` full unit suite (**996/996 PASS**, incl. `LifecycleChangeSemanticsAndDatesTest` **4/4**) + Docker Postgres 16 `LifecycleChangeTriggerDatesIntegrationTest` (**2/2 PASS**, Hibernate `ddl-auto=validate` against `V1_14..V1_29`) |

---

## 2. 12 Loop 3 Decision Brief Owner Sign-Off Inventory (`DEC-022`)

All 12 Loop 3 briefs carry non-destructive additive `DEC-022` owner `drg` (`2026-12-08 18:32 UTC` / `13:32 EST`) Accepted headers while preserving their historical Wave-2 Proposal headers verbatim (`:1-10` verified on `80adf145`):

| # | Issue | Brief Path (Baseline Verified on `80adf145`) | Loop 3 Wave / Owner |
|---|---|---|---|
| 25 | `DRG-542` | `docs/renewals-amendments/prereq/story-drg-542-proration-continuation-decision-brief.md:1-10` | Wave 19 `w03` (Verify-only) |
| 26 | `DRG-550` | `docs/renewals-amendments/prereq/story-drg-550-amendment-price-policy-decision-brief.md:1-10` | Wave 19 `w02` |
| 27 | `DRG-551` | `docs/renewals-amendments/prereq/story-drg-551-dry-run-revert-decision-brief.md:1-10` | Wave 20 `w02` |
| 28 | `DRG-552` | `docs/renewals-amendments/prereq/story-drg-552-changeline-decision-brief.md:1-10` | Wave 19 `w03` (Closed in `W19.3`) |
| 29 | `DRG-553` | `docs/renewals-amendments/prereq/story-drg-553-effective-action-dates-decision-brief.md:1-10` | Wave 19 `w03` (Closed in `W19.3`) |
| 30 | `DRG-554` | `docs/renewals-amendments/prereq/story-drg-554-cotermination-decision-brief.md:1-10` | Wave 20 `w01` |
| 31 | `DRG-559` | `docs/renewals-amendments/prereq/story-drg-559-onprem-saas-restructure-decision-brief.md:1-10` | Wave 20 `w02` |
| 32 | `DRG-560` | `docs/renewals-amendments/prereq/story-drg-560-approvals-revisions-decision-brief.md:1-10` | Wave 19 `w02` |
| 33 | `DRG-565` | `docs/renewals-amendments/prereq/story-drg-565-partial-apply-decision-brief.md:1-10` | Wave 19 `w01` |
| 34 | `DRG-566` | `docs/renewals-amendments/prereq/story-drg-566-backfill-history-decision-brief.md:1-10` | Wave 20 `w03` |
| 35 | `DRG-570` | `docs/renewals-amendments/prereq/story-drg-570-meter-provenance-decision-brief.md:1-10` | Wave 19 `w01` |
| 36 | `DRG-572` | `docs/renewals-amendments/prereq/story-drg-572-one-time-charge-decision-brief.md:1-10` | Wave 20 `w01` |

---

## 3. Live Executed Maven & Fitness Verification Results (`W19.3`)

All Maven commands executed with `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25`. **`mvnw install` was NOT executed.**

| # | Module & Scope | Exact Command | Result | Observed Surefire Counts |
|---|---|---|---|---|
| 1 | `quote-service` (full unit suite — `DRG-552`, `DRG-553`, `DRG-542`) | `cd backend && JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl services/quote-service` | **PASS** | **996/996** (`0` fail, `0` err, `0` skip in 15.27 s; includes `LifecycleChangeSemanticsAndDatesTest` `4/4`, `LifecycleChangeServiceTest`, `QuoteContinuationPolicyTest` `10/10`) |
| 2 | `quote-service` (Docker PostgreSQL 16 IT — `DRG-552`, `DRG-553`) | `cd backend && JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B test -pl services/quote-service -Dgroups=integration -DexcludedGroups='' -Dtest='LifecycleChangeTriggerDatesIntegrationTest'` | **PASS** | **2/2** on Docker PostgreSQL 16 (`0` fail, `0` err, `0` skip in 14.43 s; real Flyway `V1_1..V1_29` + Hibernate `ddl-auto=validate`, raw SQL round-trip of `service_activation_date`, `customer_acceptance_date`, `backdating_reason_code`, `TERMS_AND_CONDITIONS`, and fail-closed `422 BACKDATING_REASON_REQUIRED`) |
| 3 | `quote-service` (targeted read-only `DRG-542` check) | `cd backend && JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl services/quote-service -Dtest='QuoteContinuationPolicyTest'` | **PASS** | **10/10** (`0` fail, `0` err, `0` skip in 0.127 s) |
| 4 | `libs/rules-engine` (read-only `DRG-542` DRL corpus compile check) | `cd backend && JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl libs/rules-engine -Dtest='PricingDrlCorpusCompileTest'` | **PASS** | **14/14** (`0` fail, `0` err, `0` skip in 1.010 s; Drools `10.2.0`; asserts `amendment-proration.drl` absent from `backend/services/pricing-service/src/main/resources/rules` and all 10 remaining DRLs compile cleanly) |
| 5 | `libs/security` (ADR-016 fitness gate) | `cd backend && JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl libs/security -Dtest=SecurityBaselineFitnessTest` | **PASS** | **18/18** (`0` fail, `0` err, `0` skip in 0.482 s) |

---

## 4. Standing Runtime Holds Verification (`80adf145`)

All standing runtime feature flags, hold switches, and Loop 2 renewal automation defaults remain strictly default-off / untouched on `80adf145`:

| Hold / Property | Committed Default on `80adf145` | Exact Verified Citation (`80adf145`) |
|---|---|---|
| `opencrm.amendment.s4.enabled` | **`false`** | `backend/services/contract-asset-management/src/main/resources/application.yml:86-88`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/AssetLifecycleReadiness.java:24,37,57-60` |
| `opencrm.amendment.routing.document-path-tenants` | **`""`** (`LEGACY`) | `backend/services/contract-asset-management/src/main/resources/application.yml:89-90`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/event/AmendmentRoutingFlag.java:23,36-38,68-70` |
| `opencrm.pricing.ramp.enabled` | **`false`** | `backend/services/pricing-service/src/main/resources/application.yml:111-114`; `backend/services/quote-service/src/main/resources/application.yml:120-123` |
| `opencrm.pricing.metrics.acv-version` | **`legacy`** | `backend/services/pricing-service/src/main/resources/application.yml:108-110` |
| `opencrm.outbox.relay.enabled` | **`false`** (opt-in auto-config) | `backend/libs/common/src/main/java/com/opencrm/common/event/OutboxRelayAutoConfiguration.java:45,50`; `backend/libs/common/src/main/java/com/opencrm/common/event/OutboxHealthIndicator.java:14,50` |
| `opencrm.jev.*.enabled` | **`false`** (all services) | `backend/libs/jev-decision/src/main/java/com/opencrm/jev/JevProperties.java:13,17`; `backend/services/quote-service/src/main/resources/application.yml:107-119`; `backend/services/crm-service/src/main/resources/application.yml:109-124`; `backend/services/approval-routing/src/main/resources/application.yml:72-84` |
| `approvals.legacy-local-read-enabled` | **`true`** (dual-read hold) | `backend/services/quote-service/src/main/resources/application.yml:94-95`; `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalService.java:65` |
| CAM `V1_34` `auto_renew_enabled` / `auto_kickoff_enabled` | **`false` / `false`** | `backend/services/contract-asset-management/src/main/resources/db/migration/V1_34__add_amendment_modes_and_renewal_settings.sql:16-21`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/renewalsettings/ContractRenewalSettings.java:39-45` |

---

## 5. Known Gaps & Tooling Disclosures

1. **GitNexus Absence (`GITNEXUS_ABSENT`):** `.gitnexus/` is absent in this isolated Factory-Live worktree (`ls -la .gitnexus` -> No such file or directory); static source inspection, live Maven unit & PostgreSQL 16 IT execution, ADR-016 `SecurityBaselineFitnessTest`, and programmatic `path:line` citation verification against `80adf145` substituted.
2. **`PricingDrlCorpusCompileTest` Module Location:** `PricingDrlCorpusCompileTest` resides in `libs/rules-engine` (`backend/libs/rules-engine/src/test/java/com/opencrm/rules/drools/PricingDrlCorpusCompileTest.java:1-186`) and compiles the pricing DRL corpus directly from `backend/services/pricing-service/src/main/resources/rules` (`14/14 PASS` via `-pl libs/rules-engine -Dtest=PricingDrlCorpusCompileTest`).
3. **In-Flight Wave 19 Siblings:** `W19.1` (`DRG-570` / `DRG-565` in `contract-asset-management`) and `W19.2` (`DRG-550` / `DRG-560` in `pricing-service` + `approval-routing`) execute concurrently in sibling worktrees and are not cited here; full 19/19 reactor `backend-unit.sh` and combined PostgreSQL 16 ITs run at Wave 21 post-merge closure.
4. **Host Dev Stack Untouched:** `127.0.0.1:8081` and all other host servers/containers were left strictly untouched per `AGENTS.md`.
