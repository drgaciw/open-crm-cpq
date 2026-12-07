# DRG-337 (BC-03-12) Usage-Tier Rating Acceptance Verification & `libs/common` Event Contract Audit

- **Run ID:** `20261207-123040` (Factory-Live Wave 01 — Task `W01.3`)
- **Verified Base SHA:** `08f9ba6f` (`origin/main`, `chore(backend): address Spring repository, injection and YAML diagnostics (#1327)`)
- **Verification Date:** 2026-12-07
- **Governance Anchors:**
  - `docs/renewals-amendments/prereq/story-drg-337-usage-tier-decision-brief.md` (`OQ-337-1`..`OQ-337-14`, all `Status: Proposed`, `Owner decision: ___`)
  - `docs/adr/ADR-023-price-ramp-schedule-model.md` (Accepted 2026-10-03; D-03, D-06, D-07, D-09)
  - `docs/backlog/REQ-price-ramping.md` (`REQ-PRC-001`; D-09 split-out table & Out of Scope)
  - `docs/forge/41-price-ramp-sprint.md` (§ DRG-337 and DRG-340 — not edited)
  - Factory-Live `DEC-001` (Gate 0, Gate 2 `G2.3`, Gate 3) & `DEC-002` (`OD-03c`)
- **Mode:** Strictly read-only audit of code and tests. Zero edits to `backend/**` or `frontend/**`, zero Flyway migrations opened, zero feature flags invented or flipped.

---

## Executive Verdict

1. **DRG-337 (BC-03-12 Usage-Tier Rating for Quoting): NOT IMPLEMENTED — HELD / GOVERNANCE NO-GO (Zero Product Code Authorized).**
   - Neither AC-1 (quoting-time estimated volume rated through usage `RateTier`s into `PriceElement`s) nor AC-2 (quoting-time handoff artifact consumed by BC-09-03 / DRG-471 `RateUsage(period)`) exists in the codebase at `08f9ba6f`.
   - This is an **intentional governance/REQ-gated hold**, NOT a regression in ramp pricing or a Wave 01/02 coding gap:
     - No dedicated `REQ-usage-tier*` document exists in `docs/backlog/`.
     - All 14 residual decision forks (`OQ-337-1`..`OQ-337-14`) in `story-drg-337-usage-tier-decision-brief.md` remain `Status: Proposed` with unfilled `Owner decision: ___ (drg, time)`.
     - Accepted ADR-023 D-09 keeps usage-tier rating explicitly split out of ramp pricing (`DRG-336`) and out of `REQ-price-ramping.md`.
   - All landed adjacent artifacts (`usage-overage-charge.drl`, DB-seeded `rule-002`, `ProductType.SAAS_USAGE_METERED`, ADR-023 D-07 period-quantity tiers in `RampPeriodPricer`, DRG-432 `TIER_VOLUME` flat threshold discount in `PricingStages`, and `agents/skills/usage-based-pricing/SKILL.md`) are verified as **adjacent non-Acceptance artifacts** and are **NOT** counted as passing BC-03-12 acceptance.
   - **Code defect check on landed adjacent primitives:** **NONE blocking.** All 16 rules-engine DRL/Drools tests, 106 pricing-service unit tests, 6 pricing-service PostgreSQL Testcontainers integration tests (covering V8-guarded DB `rule-002`), and 57 contract-asset-management unit tests pass. One informational non-blocking drift was observed between classpath `usage-overage-charge.drl` (unguarded `eval`) and the V8-guarded DB seed `rule-002` (documented below; not a runtime defect because `PricingExecutionService` loads rules from the DB and does not insert `QuoteFact` into the main rule session).
2. **`backend/libs/common` Event Contract Health (DRG-505 Baseline Safety): PASS (Clean).**
   - All 63 registered contracts (58 `PUBLISHED`, 5 `RESERVED`) match all 63 `KafkaTopics` constants with single-emitter enforcement and backward-compatible schema evolution.
   - `EventContractRegistryTest` (8/8), `KafkaTopicsTest` (2/2), `PublishedSchemaCompatibilityTest` (3/3), `EventContractFitnessTest` (5/5) all **PASS** (18/18).
   - Extended `QuoteAcceptedEvent` & correlation contract checks (`QuoteAcceptedEventToleranceTest` 4/4, `QuoteAcceptedEventAmendmentFieldsTest` 4/4, `RampAcceptedEventContractTest` 2/2, `PublishedEventContractTest` 5/5, `PublishedPayloadToleranceTest` 172/172, `EventCorrelationTest` 6/6) all **PASS** (193/193).
   - `QuoteAcceptedEvent` v1 (`cpq.quote.status.accepted`) confirms every field assumed by ADR-024/025 and DRG-505 (`quoteId`, `tenantId`, `customerId`, `totalAmount`, `currencyCode`, `lineItems` with `null` = "not provided", `correlation`, `deal`, `amendmentDocumentId`).
3. **Standing Holds (Gate 0 G0.2): ALL INTACT.**

---

## 1. DRG-337 (BC-03-12) Acceptance Traceability Matrix

| Criterion / Gate | Source Anchor | Codebase Reality at `08f9ba6f` | Verdict | Classification |
|---|---|---|---|---|
| **Dedicated Usage-Tier REQ** (`REQ-usage-tier-rating` or owner-named equivalent) | `story-drg-337-usage-tier-decision-brief.md` (`A6`, `OQ-337-1`); `REQ-price-ramping.md:186` | `docs/backlog/` contains only `ADR-configuration-api-reconciliation.md`, `CPQ_API_CONTRACT_MATRIX.md`, `REQ-jev-openrouter-model-selection.md`, and `REQ-price-ramping.md` (which explicitly marks BC-03-12 "not covered here" and "Out of scope"). No `REQ-usage-tier*` file exists. | **FAIL (Missing Prerequisite)** | **Governance / REQ-Gated NO-GO** (`OQ-337-1`) |
| **Owner Closure of Residual Forks (`OQ-337-1`..`OQ-337-14`)** | `story-drg-337-usage-tier-decision-brief.md:91-108,256-262` | Every row `OQ-337-1` through `OQ-337-14` is `Status: Proposed` with `Owner decision: ___ (drg, time)`. Implementation brief gate §1–§3 explicitly declares product code, Flyway migrations, and flags **NO-GO**. | **HELD / NO-GO** | **Governance / Owner-Decision Gate** (`OQ-337-10`, `OQ-337-11`) |
| **RateTier Boundary vs BC-03-05 (`DRG-435`)** | `story-drg-337-usage-tier-decision-brief.md` (`A6`, `OQ-337-2`) | Zero `RateTier` / `rate_tier` symbols exist anywhere in `backend/` or `frontend/` (`rg` returned 0 code hits). Only DRG-432 `LineInputs.VolumeTier` (single flat threshold discount rate) and `RampPeriodPricer` named-seat tiers exist — neither defines a consumption-based usage `RateTier` model or draws the BC-03-05 vs BC-03-12 boundary. | **UNSPECIFIED / NOT IMPLEMENTED** | **Governance / REQ-Gated NO-GO** (`OQ-337-2`) |
| **BC-03-12 AC-1:** Estimated volume rated through usage tiers -> `PriceElement` | `story-drg-337-usage-tier-decision-brief.md` (`A5`, `A1`); `REQ-price-ramping.md:214` | Not implemented. `ProcedureStageType` (`backend/services/pricing-service/.../procedure/ProcedureStageType.java:4-10`) has only `LIST_PRICE`, `CONTRACTED_PRICE`, `TIER_VOLUME`, `ADJUSTMENTS`, `MARGIN_GUIDANCE` (no usage-rating stage). `PricingStages.tierVolume` (`PricingStages.java:58-70`) applies a single whole-line threshold discount rate (`fromQuantity <= quantity`), NOT graduated/tiered estimated-usage volume rating. `PriceElement` (`PriceElement.java:17-25`) models unit-price waterfall deltas only. | **NOT IMPLEMENTED** | **Governance / REQ-Gated NO-GO** (NOT a code defect) |
| **BC-03-12 AC-2:** Quoting-time output available to BC-09-03 (`DRG-471` `RateUsage(period)`) | `story-drg-337-usage-tier-decision-brief.md` (`A5`, `OQ-337-3`); `cluster-c-trueup-and-meters-decision-frame.md:58,261`; `drg-470-idempotent-usage-ingestion-decision-brief.md:4,93,101` | Not implemented. Neither `QuoteAcceptedEvent.LineItemSnapshot` (`QuoteAcceptedEvent.java:215-242`) nor any quote/pricing DTO carries a quoting-time usage `RateTier` schedule or handoff artifact for BC-09-03 (`DRG-471`, Backlog). Furthermore, CAM `SubscriptionModelClassifier` (`SubscriptionModelClassifier.java:20-38`) and `AcceptedRampValidator` (`AcceptedRampValidator.java:26-29,294-300`) intentionally exclude/reject `SAAS_USAGE_METERED`, `SAAS_USAGE`, and `SAAS_CREDITS` from fixed-recurring/ramp ingest. | **NOT IMPLEMENTED** | **Governance / REQ-Gated NO-GO** (`OQ-337-3`) |
| **ADR-023 D-09 Split Integrity (No Conflation with Ramp `DRG-336` or Credit Draw-Down `DRG-340`)** | `ADR-023:23,104-111`; `REQ-price-ramping.md:174,186,214-215,223`; `forge/41-price-ramp-sprint.md:86,481-483` | Preserved. Ramp pricing (`RampPeriodPricer.java:21-24,111-125`) prices fixed-recurring lines using each period's own quantity (`ADR-023 D-07`); `PricingExecutionService.java:416-427` restricts scheduled reusable rates to `SAAS_SEAT_NAMED`, `SAAS_SEAT_CONCURRENT`, `ONPREM_SUPPORT`, `HYBRID_MIGRATION_RAMP`. No usage-tier or prepaid credit draw-down code is folded into ramp. | **PASS (Split Preserved)** | **Standing ADR-023 Invariant** (`OQ-337-4`, `OQ-337-8`, `OQ-337-9`) |

---

## 2. Audit of Landed Adjacent Artifacts (Explicitly Non-Acceptance for BC-03-12)

Per `DEC-001` Gate 2 `G2.3` and `story-drg-337-usage-tier-decision-brief.md` (`OQ-337-7`, `OQ-337-8`), the following existing artifacts relate to "usage" or "tiers" in name or domain neighborhood, and are explicitly verified as **NOT** satisfying DRG-337 / BC-03-12:

1. **`usage-overage-charge.drl` & DB-seeded `rule-002` (`Usage Overage Charge`, salience 610):**
   - **Files:** `backend/services/pricing-service/src/main/resources/rules/usage-overage-charge.drl:1-19`, `backend/services/pricing-service/src/main/resources/db/migration/V2__seed_default_rules.sql:41-64`, `backend/services/pricing-service/src/main/resources/db/migration/V8__guard_managed_seed_optional_inputs.sql:6-16`.
   - **What it actually does:** Computes a single flat linear overage (`(actualUnits - includedUnits) * overageRate`) on `QuoteFact` metadata (`overageAmount`, `explanationCode = USAGE_OVERAGE_APPLIED`).
   - **Why it is NOT BC-03-12:** Operates on post-hoc `actualUnits` vs `includedUnits` with a single scalar `overageRate` — it has no multi-bracket `RateTier` table, no estimated-volume quoting model, no `PriceElement` output, and no handoff contract to BC-09-03. Furthermore, `PricingExecutionService.java:489-491` inserts `Customer`, `PricingContext`, and `PricingLineResult` into Drools — **not** `QuoteFact` — so `rule-002` does not fire on live `/api/v1/pricing/execute` calls.
   - **Informational drift observation (non-blocking, not a runtime defect):** `V8__guard_managed_seed_optional_inputs.sql:7-10` added null guards (`$quote.getString("includedUnits") != null && $quote.getString("actualUnits") != null && $quote.getString("overageRate") != null`) to the DB-seeded `rule-002` (verified passing in `ManagedSeedOptionalInputsIntegrationTest`), whereas the classpath mirror `usage-overage-charge.drl:10-16` remains unguarded (`$quote.getInt("includedUnits") < $quote.getInt("actualUnits")`). Because `PricingExecutionService` executes DB rules (not classpath `.drl` files) and classpath `usage-overage-charge.drl` is only compiled by `PricingDrlCorpusCompileTest` and inspected for salience by `PricingDrulesGoldenFixtureTest:239`, this causes no runtime failure today. If any future test or loader executes classpath `usage-overage-charge.drl` against a `QuoteFact` lacking those keys, it would throw `NullPointerException` on unboxing; keep tracked as a low-priority cleanup item only if classpath execution is ever added (out of Wave 01 scope).
2. **`ProductType.SAAS_USAGE_METERED` (and `SAAS_USAGE`, `SAAS_TIERED`, `SAAS_BASE_OVERAGE`, `SAAS_CREDITS`):**
   - **Files:** `backend/services/product-service/src/main/java/com/opencrm/product/catalog/ProductType.java:6`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/product/ProductType.java:11-16,35`, `product-service` migrations `V1` & `V1_8`, frontend catalog labels (`product.model.ts:16,41`, `catalog-list.component.ts:262`).
   - **What it actually does:** Catalog classification enum + DB check constraint + margin floor scope classification (`MarginGovernanceTest.java:278`).
   - **Explicit exclusions verified in code & tests:**
     - `PricingExecutionService.java:419-426` rejects ramp schedules on non-fixed product types (only `SAAS_SEAT_NAMED`, `SAAS_SEAT_CONCURRENT`, `ONPREM_SUPPORT`, `HYBRID_MIGRATION_RAMP` are allowed).
     - `SubscriptionModelClassifier.java:20-38` intentionally omits `SAAS_USAGE_METERED` (`SubscriptionModelClassifierTest.java:40` asserts `map("SAAS_USAGE_METERED").isEmpty()`).
     - `AcceptedRampValidator.java:26-29,294-300` and `SubscriptionModelIngestRejectionTest.java:64,96,109` reject `SAAS_USAGE_METERED` / `SAAS_USAGE` / `SAAS_CREDITS` from typed ramp/subscription ingest (`REASON_UNKNOWN_MODEL`).
   - **Why it is NOT BC-03-12:** An enum/catalog label is not usage-tier rating delivery.
3. **ADR-023 D-07 Period-Quantity Ramp Tiers (`RampPeriodPricer`):**
   - **Files:** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ramp/RampPeriodPricer.java:21-24,108-125`, `PricingRampEngineTest.java`.
   - **What it actually does:** Applies `SAAS_SEAT_NAMED` volume discount tiers (7% at >=100, 12% at >=500, 18% at >=1000) using each ramp period's own seat quantity.
   - **Why it is NOT BC-03-12:** Explicitly fixed-recurring seat ramp pricing per Accepted ADR-023 D-07 (`A2`, `OQ-337-8`), not consumption-based usage-tier rating.
4. **DRG-432 `ProcedureStageType.TIER_VOLUME` & `LineInputs.VolumeTier`:**
   - **Files:** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:57-70`, `LineInputs.java:49-58`, `WaterfallExecutorTest.java:99-104`.
   - **What it actually does:** Pure procedure stage applying the highest reached whole-line threshold `discountRate` (`fromQuantity <= quantity`) to the running unit price and emitting one `PriceElement(TIER_VOLUME, DISCOUNT, ...)`.
   - **Why it is NOT BC-03-12:** Models whole-line quantity discount thresholds (adjacent to BC-03-05 `DRG-435`), not estimated-usage consumption tiers (graduated/stairstep/block rate cards) or BC-09-03 quoting handoff.
5. **`agents/skills/usage-based-pricing/SKILL.md`:**
   - **File:** `agents/skills/usage-based-pricing/SKILL.md:1-51`.
   - **What it actually does:** Static agent skill prompt documenting conceptual overage/prepaid/floor workflow and referencing an unimplemented curl payload (`actualUsage`, `prepaidAllowance`, `committedSpendFloor`) that does not match `PricingContext`. Explicitly non-Acceptance (`OQ-337-7`).

---

## 3. Standing Holds & Migration Band Verification (Gate 0 G0.2)

Verified by reading committed config and migration directories at `08f9ba6f`:

| Hold / Guard | Verified Location | Observed Value at `08f9ba6f` | Status |
|---|---|---|---|
| `opencrm.pricing.ramp.enabled` | `pricing-service/.../application.yml:113`, `quote-service/.../application.yml:122` | `false` on both services | **INTACT** |
| `opencrm.pricing.metrics.acv-version` | `pricing-service/.../application.yml:110` | `legacy` | **INTACT** |
| `opencrm.pricing.margin.source` | `pricing-service/.../application.yml:119` | `placeholder` | **INTACT** |
| No invented `opencrm.pricing.usage*` flag | `rg "opencrm\.pricing\.usage" backend/` | 0 occurrences | **INTACT** |
| `approvals.legacy-local-read-enabled` | `quote-service/.../application.yml:95` | `${APPROVALS_LEGACY_LOCAL_READ:true}` | **INTACT** |
| `opencrm.jev.*.enabled` | `quote-service/.../application.yml:108,117` | `false` | **INTACT** |
| CAM asset holds (`legacy-acceptance-write-enabled`, `effective-activation.enabled`) | `EffectiveAssetActivation.java:53`, `EffectiveAssetActivationJob.java:11` | default `false` / gated on `havingValue = "true"` | **INTACT** |
| `order-service` baseline port & no premature migrations/flags | `order-service/.../application.yml:16` | `server.port: 8092`; untouched by `w03` | **INTACT** |
| Pricing / Quote / CAM Flyway migrations | `pricing-service` (`V1`..`V19`), `quote-service` (`V1`..`V1_28`), `contract-asset-management` (`V1_1`..`V1_28`) | Zero usage-tier tables or migrations added | **INTACT** |

---

## 4. `backend/libs/common` Event Contract Audit (DRG-505 Baseline Safety)

### 4.1 Registry & Topic Parity (`08f9ba6f`)
- **`EventContractRegistry.java`:** 63 total contracts (**58 `PUBLISHED`**, **5 `RESERVED`**), 1:1 with **63** topic constants in `KafkaTopics.java`.
- **Single-producer fitness (`EventContractFitnessTest`):** Confirmed 5/5 PASS — every `PUBLISHED` contract has exactly one publish call site in its owning service and every `RESERVED` contract has zero.
- **No `COMMAND` contracts added to `libs/common`:** Confirmed consistent with Accepted DRG-505 Q3 and `DEC-002` `OD-03a` (deferred to DRG-464).

### 4.2 `QuoteAcceptedEvent` v1 Contract Verification (ADR-024 / ADR-025 / DRG-505 Readiness)
Verified directly in `backend/libs/common/src/main/java/com/opencrm/common/event/dto/QuoteAcceptedEvent.java:39-296`:
- **Topic & Version:** `cpq.quote.status.accepted`, `EVENT_TYPE = "QuoteAccepted"`, `EVENT_VERSION = 1` (`EventContractRegistry.QUOTE_ACCEPTED_V1`, owner `quote-service`, `PUBLISHED`).
- **ADR-024 / ADR-025 Required Fields Present & Verified:**
  - `quoteId` (`String`, line 52) — ADR-025 D-04 correlation key for one Q2R saga per `quoteId`.
  - `tenantId` (`String`, lines 76–77, `@JsonInclude(NON_NULL)`) — nullable interim Entra `tid` (`null` on legacy/service-token payloads).
  - `customerId` (`String`, line 54), `totalAmount` (`BigDecimal`, line 55), `currencyCode` (`String`, line 56), `acceptedAt` (`Instant`, line 53).
  - `lineItems` (`List<LineItemSnapshot>`, line 65) — Javadoc lines 27–32 explicitly contract that `null` means **"not provided"** (pre-PR #575 outbox rows), never "no lines", pinned by `QuoteAcceptedEventToleranceTest#readsAPayloadWrittenBeforeLineItemsExisted`.
  - `correlation` (`CorrelationSnapshot`: `correlationId`, `causationId`, `sourceService`, lines 63, 198–202).
  - `deal` (`DealSnapshot`: `dealExternalId`, `dealType`, lines 64, 166–169).
  - `amendmentDocumentId` (`String`, lines 68–69, `@JsonInclude(NON_NULL)`).
  - `pricing` (`PricingSnapshot`: `totalAmount`, `currencyCode`, `arr`, `tcv`, `acv`, `exitArr`), `terms` (`TermSnapshot`: `termMonths`, `startDate`, `endDate`), `subscriptionChange` (`SubscriptionChangeSnapshot`).
- **Unknown-Property Tolerance:** `@JsonIgnoreProperties(ignoreUnknown = true)` on top-level and all nested snapshot classes, proven under `FAIL_ON_UNKNOWN_PROPERTIES` by `QuoteAcceptedEventToleranceTest` (4/4), `QuoteAcceptedEventAmendmentFieldsTest` (4/4), and `PublishedPayloadToleranceTest` (172/172).

---

## 5. Verification Commands & Exact Results

All commands were executed inside `/home/nimo/worktrees/factory-live/open-crm-cpq/20261207-123040/w03/backend` with `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25` (Temurin 25) and without running `mvnw install` (per Wave 01 ruling to avoid parallel `~/.m2` races).

| # | Command | Scope / Purpose | Result | Exact Test Counts |
|---|---|---|---|---|
| 1 | `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl libs/common -Dtest="EventContractRegistryTest,EventContractFitnessTest,PublishedSchemaCompatibilityTest,KafkaTopicsTest"` | Required `plan.md` W01.3 `libs/common` event contract audit | **PASS** (4.6s) | **18/18** (`EventContractRegistryTest`: 8, `KafkaTopicsTest`: 2, `PublishedSchemaCompatibilityTest`: 3, `EventContractFitnessTest`: 5; 0 failures, 0 errors, 0 skipped) |
| 2 | `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl libs/common -Dtest="QuoteAcceptedEventToleranceTest,QuoteAcceptedEventAmendmentFieldsTest,RampAcceptedEventContractTest,PublishedEventContractTest,PublishedPayloadToleranceTest,EventCorrelationTest"` | Supplemental `QuoteAcceptedEvent` v1 & `EventCorrelation` verification | **PASS** (1.4s) | **193/193** (`EventCorrelationTest`: 6, `QuoteAcceptedEventAmendmentFieldsTest`: 4, `PublishedPayloadToleranceTest`: 172, `PublishedEventContractTest`: 5, `RampAcceptedEventContractTest`: 2, `QuoteAcceptedEventToleranceTest`: 4) |
| 3 | `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl libs/rules-engine,services/pricing-service -Dtest="PricingDrlCorpusCompileTest,Drools844CompatibilityEvidenceTest"` | Exact `plan.md` W01.3 command (multi-module) | **PARTIAL / SUREFIRE NO-MATCH ON `pricing-service`** | `libs/rules-engine`: **PASS** (16/16). `services/pricing-service`: Surefire exited with `No tests matching pattern` because both test classes reside in `libs/rules-engine` (requires `-Dsurefire.failIfNoSpecifiedTests=false` or single-module `-pl libs/rules-engine`, verified in #4 & #5 below). |
| 4 | `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl libs/rules-engine -Dtest="PricingDrlCorpusCompileTest,Drools844CompatibilityEvidenceTest"` | Verbatim DRL corpus compile (Drools 10.2.0, including `usage-overage-charge.drl`) & Drools compatibility | **PASS** (2.4s) | **16/16** (`PricingDrlCorpusCompileTest`: 14, `Drools844CompatibilityEvidenceTest`: 2; 0 failures, 0 errors, 0 skipped) |
| 5 | `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl services/pricing-service -Dtest="PricingDrulesGoldenFixtureTest,WaterfallExecutorTest,PricingRampEngineTest,MarginGovernanceTest,PricingProductAuthorityTest"` | Targeted pricing-service DRL golden fixtures, DRG-432 `TIER_VOLUME`, ADR-023 D-07/D-06 ramp engine, `SAAS_USAGE_METERED` margin & product authority tests | **PASS** (9.4s) | **106/106** (`PricingProductAuthorityTest`: 4, `MarginGovernanceTest`: 35, `PricingDrulesGoldenFixtureTest`: 33, `PricingRampEngineTest`: 13, `WaterfallExecutorTest`: 21) |
| 6 | `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl services/contract-asset-management -Dtest="SubscriptionModelClassifierTest,AcceptedRampValidatorTest,SubscriptionModelIngestRejectionTest"` | Verify CAM intentionally excludes/rejects `SAAS_USAGE_METERED` / `SAAS_USAGE` / `SAAS_CREDITS` from fixed-recurring/ramp ingest | **PASS** (7.2s) | **57/57** (`SubscriptionModelClassifierTest`: 13, `SubscriptionModelIngestRejectionTest`: 11, `AcceptedRampValidatorTest`: 33) |
| 7 | `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Pintegration-tests test -pl services/pricing-service -Dtest="ManagedSeedOptionalInputsIntegrationTest"` | Docker PostgreSQL 16 Testcontainers test verifying DB-managed `rule-002` (`Usage Overage Charge`) after V8 optional-input guards | **PASS** (38.7s) | **6/6** (0 failures, 0 errors, 0 skipped; Docker Testcontainers executed cleanly) |

---

## 6. Known Gaps & Tooling Disclosures (Gate 3)

- **GitNexus:** `.gitnexus/` is not present inside the isolated worktree `/home/nimo/worktrees/factory-live/open-crm-cpq/20261207-123040/w03`. No existing production or test symbols were edited by this task (new docs-only report). Symbol/file auditing was performed with `rg` and direct source reads. Any future code edit implementing DRG-337 MUST run live GitNexus `impact` and `detect_changes` on an indexed checkout.
- **Unexecuted Full-Suite Integration / Frontend / UAT Checks:** Only targeted unit tests (390 tests across `libs/common`, `libs/rules-engine`, `pricing-service`, `contract-asset-management`) and the targeted `ManagedSeedOptionalInputsIntegrationTest` (6 PostgreSQL Testcontainers tests) were executed for W01.3. Other `*IntegrationTest` classes, frontend CI (`scripts/ci/frontend.sh`), and browser UAT scripts were outside W01.3 scope and are not claimed as run.
- **Linear / Notion Live Read:** Not re-queried in W01.3; governance state is anchored on committed repository artifacts at `08f9ba6f` (`story-drg-337-usage-tier-decision-brief.md`, `ADR-023`, `REQ-price-ramping.md`, `forge/41-price-ramp-sprint.md`) and Factory-Live `DEC-001` / `DEC-002`.

---

## 7. Recommendations

1. **Keep DRG-337 (BC-03-12) HELD / Backlog — Do NOT schedule Wave 02 product code for DRG-337.**
   - All blocking gaps are governance/REQ-gated (`OQ-337-1`..`OQ-337-14` open, no `REQ-usage-tier-rating`, BC-03-05 vs BC-03-12 `RateTier` boundary unspecified, BC-09-03 / DRG-471 handoff artifact unspecified).
   - No product code, Flyway migration, or `opencrm.pricing.usage*` flag should be opened until the project owner closes the blocking `OQ-337-*` forks and approves a dedicated usage-tier REQ.
2. **Do NOT misclassify DRG-337 as passing under DRG-283 / DRG-336.**
   - In final run reporting, report DRG-337 separately as **UNIMPLEMENTED / GOVERNANCE-HELD (`OQ-337-1..14`, ADR-023 D-09)**, with adjacent artifacts (`usage-overage-charge.drl`, `ProductType.SAAS_USAGE_METERED`, ADR-023 D-07 ramp period tiers, DRG-432 `TIER_VOLUME`) explicitly excluded from BC-03-12 acceptance.
3. **No Wave 02 defect fix required for landed adjacent usage/DRL code or `libs/common` event contracts.**
   - `libs/common` event contracts and `QuoteAcceptedEvent` v1 are verified green and safe as the DRG-505 baseline.
   - Optional future low-priority hygiene (outside Wave 01/02 critical path): align classpath `usage-overage-charge.drl` null guards with `V8__guard_managed_seed_optional_inputs.sql` if classpath execution of that DRL is ever introduced.
