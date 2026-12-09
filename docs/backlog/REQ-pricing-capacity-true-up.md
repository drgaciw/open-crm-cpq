# Requirement Specification: Capacity True-Up Pricing (`[Pricing F6]`)

**ID:** REQ-PRC-F6  
**Story:** `DRG-1034` (`[Pricing F6]` Capacity True-Up — Rolling-Window Licence Overage, Tolerance, Pack Rounding, Backdating & Dry-Run Preview)  
**Status:** `Proposed (shipped calculator documented from code on 6813e1dc; TU-1 Decision 8 NEEDS_OWNER (drg only))`  
**Grounded Base SHA:** `6813e1dc` (`factory/20261207-123040/integration`, including Wave 39 `W39.3` commit `80d4b8f4`)  
**Related:** `DRG-569` (RA-35), `DRG-570`, [NFR-pricing-shared.md](./NFR-pricing-shared.md), [REQ-usage-tier-rating.md](./REQ-usage-tier-rating.md), [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md).

> **Honest Disclosures (`6813e1dc`):**
> - **Notion MCP:** Live Notion MCP sync returned `401 unauthorized` during Sprint 2; this repository file is the authoritative versioned specification until Notion credentials are restored by the owner (`drg`).
> - **GitNexus:** `.gitnexus/` is absent in this isolated worker checkout (`GITNEXUS_ABSENT`); every `path:line` citation below was verified directly against `git show 6813e1dc:<path>`.
> - **Standing Holds Preserved:** Authorizes zero code, migration, or runtime flag changes (`opencrm.pricing.ramp.enabled=false`, `opencrm.jev.*.enabled=false`, `approvals.legacy-local-read-enabled=true`).

---

## 1. Scope

- **In Scope:** Licence capacity overage assessed against a contracted entitlement over a rolling measurement window (`[assessmentDate.minusMonths(windowMonths), assessmentDate]`, default `9` months) in `contract-asset-management`, including tolerance gating, pack ceiling rounding, overage rate modes, backdated maintenance arrears, true-down shortfall tracking, frozen-snapshot guards, policy precedence, and read-only dry-run previews.
- **Out of Scope:** Periodic metered usage-tier rating (`GRADUATED`, `VOLUME`, `STAIRSTEP` — covered in `[Pricing F9]` [REQ-usage-tier-rating.md](./REQ-usage-tier-rating.md)), invoice generation / billing settlement, and true-up waiver approval workflows (tracked as `[Pricing F13]` Trigger #7 in [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md)).

---

## 2. Shipped Rules & Exact Implementation Nuances (`6813e1dc`)

### 2.1 Core Calculation Engine & Persistence Inventory

| Component | Shipped Behavior on `6813e1dc` | Grounded Anchor (`6813e1dc`) |
|---|---|---|
| `CapacityTrueUpPolicyCalculator` | Pure deterministic `BigDecimal` calculator (`QUANTITY_SCALE = 4`, `RATE_SCALE = 4`, `AMOUNT_SCALE = 2`, `HALF_UP`) computing: `toleranceThreshold = entitlement * (1 + tolerancePct / 100)`, `roundedOverageUnits = ceil(rawExceedance / packSize) * packSize`, `licenceAmount = roundedOverageUnits * effectiveOverageUnitRate`, single-round `backdatingAmount = excessCoreMonths * annualMaintenanceRate / 12`, and order-independent 64-hex SHA-256 `traceDigest` | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:36-46`, `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:94-222`, `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:383-452` |
| `MeasurementAggregation` (All 5 Shipped Modes) | `PEAK` (default), `AVERAGE` (`OQ8-A` `wholeUnitRounding = Boolean.TRUE` default, overridable to `Boolean.FALSE`), `SUM`, `P95` (nearest-rank `rank = (95 * n + 99) / 100`), `END_OF_PERIOD` (latest `windowEnd`, tie-break latest `windowStart`, then lowest `usageRecordId`) | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:255-308`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/TrueUpPolicyRule.java:32-43` |
| `OverageRateMode` & Defaults | `CONTRACTED` (default), fail-closed `LIST` (`INVALID_POLICY` when `listUnitRate` is null), `MULTIPLIER` (`overageUnitRate * overageMultiplier`, fail-closed if `<= 0`). Baseline defaults (`TrueUpPolicyRule.defaults`): `DEFAULT` scope, `PEAK`, `9` months, `0.0000` tolerance, pack `1`, `BackdatingRule.NONE`, `TrueDownRule.NEVER`, `OverageRateMode.CONTRACTED`, `wholeUnitRounding = true` | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/TrueUpPolicyRule.java:85-105`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:224-232`, `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:341-365` |
| `UsageRatingPersistenceService` & `UsageRatingController` | `POST /api/v1/contracts/usage-rating/true-up` (`Admin`-only, `SERIALIZABLE` tx persisting `CapacityTrueUpAssessment` + BC-20 `AuditEntry`). Read-only dry-run preview `POST /api/v1/contracts/usage-rating/true-up/preview` (`previewTrueUp`, `@Transactional(readOnly = true)`, commercial roles + `Admin`) computes `CapacityTrueUpPreviewDto` with **zero assessment writes and zero audit writes** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/persistence/UsageRatingPersistenceService.java:218-316`, `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/persistence/UsageRatingPersistenceService.java:318-383`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/persistence/UsageRatingController.java:60-77` |

### 2.2 Critical Shipped Implementation Nuances (Must Be Reviewed Under Decision 8)

1. **Tolerance Cliff Semantics Today (`TU-1` — `NEEDS_OWNER (drg only)`):**
   - When `entitlement < measuredUsage <= toleranceThreshold`, the calculator returns `TrueUpOutcome.WITHIN_TOLERANCE` with `licenceAmount = 0.00`, `backdatingAmount = 0.00`, `trueUpAmount = 0.00` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:164-168`).
   - Once `measuredUsage > toleranceThreshold`, the calculator enters `TrueUpOutcome.TRUE_UP_REQUIRED` and charges the **entire exceedance over `entitlement`** (`rawExceedance = measuredUsage - entitlement`, **cliff semantics**), NOT only the excess above `toleranceThreshold` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:169-174`).
2. **Whole-Rule Precedence vs Per-Field Merging Gap (`OQ10` Nuance Discovered in Wave 39):**
   - `TrueUpPolicyScope` defines the 5 rungs in ordinal order `CLAUSE > LINE > AGREEMENT > ACCOUNT > DEFAULT` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/TrueUpPolicyScope.java:7-13`).
   - `CapacityTrueUpPolicyCalculator.resolveWinningPolicy(...)` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:48-51`, `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:74-91`) sorts candidates by `(scope ordinal ASC, policyVersion DESC, policyId ASC)` and selects **one winning whole `TrueUpPolicyRule` record** (falling back to `TrueUpPolicyRule.defaults(BigDecimal.ZERO)` when empty).
   - **Explicit Gap Against Per-Field `OQ10`:** Unlike `[Pricing F7]` `RenewalUpliftResolver`, shipped capacity true-up does **not** merge individual unset fields from lower rungs onto a partial higher-rung rule. Aligning whole-rule vs per-field inheritance is explicitly preserved under Decision 8 (`§4`).

---

## 3. Acceptance Criteria (`AC-TU-1..6`)

All six acceptance criteria below are pinned to shipped behavior on `6813e1dc` in `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/rating/CapacityTrueUpAcceptanceCriteriaTest.java:39-316` (plus Scenario 2 worked tests in `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/rating/CapacityTrueUpScenario2Test.java:38-407`).

### `AC-TU-1` — Within-Tolerance & Exact Boundary Zero Charge
- **Requirement:** Given `contractedEntitlement = 100`, `tolerancePct = 5%` (`toleranceThreshold = 105.0000`), `packSize = 8`, `overageUnitRate = 40.00`:
  - At `PEAK = 104` -> `outcome = WITHIN_TOLERANCE`, `rawExceedance = 4.0000`, `roundedOverageUnits = 0.0000`, `licenceAmount = 0.00`, `trueUpAmount = 0.00`.
  - At exact inclusive boundary `PEAK = 105` -> still `outcome = WITHIN_TOLERANCE`, `rawExceedance = 5.0000`, `roundedOverageUnits = 0.0000`, `trueUpAmount = 0.00`.
- **Verification Anchors (`6813e1dc`):** `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:122-123`, `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:164-168`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/rating/CapacityTrueUpAcceptanceCriteriaTest.java:46-71` (`acTu1WithinToleranceAndExactBoundaryYieldZeroCharge`).

### `AC-TU-2` — Cliff Exceedance, Pack Ceiling Rounding & All 5 Aggregation Modes
- **Requirement:** Given `contractedEntitlement = 100`, `tolerancePct = 5%`, `packSize = 8`, `overageUnitRate = 40.00`:
  - At `PEAK = 113` -> `outcome = TRUE_UP_REQUIRED`, shipped cliff `rawExceedance = 13.0000` (over `100`, NOT `113 - 105 = 8`), `roundedOverageUnits = ceil(13 / 8) * 8 = 16.0000`, `licenceAmount = 640.00`, `trueUpAmount = 640.00`.
  - All 5 shipped aggregation modes MUST evaluate deterministically:
    - `AVERAGE` (with `OQ8-A` default `wholeUnitRounding = true`): `(100 + 110 + 113) / 3 = 107.6667 -> 108.0000` -> `exceedance = 8.0000`, `rounded = 8.0000`, `charge = 320.00`.
    - `SUM`: `40 + 40 + 33 = 113.0000` -> `13 -> 16 -> 640.00`.
    - `P95`: nearest-rank over 20 observations `[96..115]` -> 19th sorted = `114.0000` -> `14 -> 16 -> 640.00`.
    - `END_OF_PERIOD`: latest `windowEnd` (`113.0000` despite earlier peak `130`) -> `13 -> 16 -> 640.00`.
- **Verification Anchors (`6813e1dc`):** `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:169-174`, `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:255-308`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/rating/CapacityTrueUpAcceptanceCriteriaTest.java:73-147` (`acTu2CliffExceedancePackRoundingAndAllFiveAggregationModes`).

### `AC-TU-3` — Under-Entitlement True-Down (`AT_RENEWAL` vs Default `NEVER`)
- **Requirement:** Given `measuredUsage = 96` below `contractedEntitlement = 100`:
  - With `TrueDownRule.AT_RENEWAL` -> `outcome = NO_EXCEEDANCE`, `carryForwardShortfall = 4.0000`, `licenceAmount = 0.00`, `trueUpAmount = 0.00` (non-credit shortfall surfaced for renewal only).
  - With `TrueDownRule.NEVER` (shipped default) -> `outcome = NO_EXCEEDANCE`, `carryForwardShortfall = 0.0000`, `trueUpAmount = 0.00` (zero negative credits).
- **Verification Anchors (`6813e1dc`):** `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:156-163`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/rating/CapacityTrueUpAcceptanceCriteriaTest.java:149-172` (`acTu3TrueDownAtRenewalVsNeverDefault`).

### `AC-TU-4` — Frozen Snapshot Guard (`FROZEN_SKIPPED`)
- **Requirement:** When `snapshotFrozen == true`, evaluation MUST return `outcome = FROZEN_SKIPPED` with `rawExceedance = 0.0000`, `roundedOverageUnits = 0.0000`, `licenceAmount = 0.00`, `excessCoreMonths = 0.0000`, `backdatingAmount = 0.00`, `carryForwardShortfall = 0.0000`, and `trueUpAmount = 0.00`, regardless of over- or under-entitlement usage.
- **Verification Anchors (`6813e1dc`):** `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:151-155`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/rating/CapacityTrueUpAcceptanceCriteriaTest.java:174-191` (`acTu4FrozenSnapshotYieldsFrozenSkippedAndZeroCharge`).

### `AC-TU-5` — Backdating Arrears (`FROM_WINDOW_START` Single-Round Scale 2)
- **Requirement:** Given `BackdatingRule.FROM_WINDOW_START` (or `FROM_FIRST_EXCEEDANCE`) and a positive `annualMaintenanceRate`, when `outcome == TRUE_UP_REQUIRED`, arrears MUST equal `excessCoreMonths * annualMaintenanceRate / 12` computed with a **single rounding** to scale `2` (`HALF_UP`) rather than multiplying by a pre-rounded monthly rate, and added to `licenceAmount` to form `trueUpAmount`.
- **Worked Reference (`W39.3`):** Entitlement `100`, observations `[103, 107, 113]` -> `excessCoreMonths = 3 + 7 + 13 = 23.0000`, `annualMaintenanceRate = 500.00` -> `backdatingAmount = 23 * 500 / 12 = 958.33` (NOT `23 * 41.67 = 958.41`), `licenceAmount = 640.00`, `trueUpAmount = 1598.33`.
- **Verification Anchors (`6813e1dc`):** `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:176-188`, `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:234-253`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/rating/CapacityTrueUpAcceptanceCriteriaTest.java:193-218` (`acTu5BackdatingFromWindowStartSingleRoundingArrears`).

### `AC-TU-6` — 5-Rung Precedence & Read-Only Dry-Run Preview
- **Requirement:**
  1. Policy resolution MUST enforce strict 5-rung precedence `CLAUSE > LINE > AGREEMENT > ACCOUNT > DEFAULT` (falling back to `DEFAULT` when candidate list is empty), regardless of input list ordering (currently whole-rule winner selection per `§2.2`; per-field `OQ10` alignment tracked in Decision 8).
  2. Read-only dry-run preview (`UsageRatingPersistenceService.previewTrueUp` / `POST /api/v1/contracts/usage-rating/true-up/preview`) MUST return deterministic `CapacityTrueUpPreviewDto` with **zero** `CapacityTrueUpAssessmentRepository`, `RatedUsagePeriodRepository`, `AuditTrailService`, or outbox writes.
- **Verification Anchors (`6813e1dc`):** `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:48-51`, `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:74-91`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/persistence/UsageRatingPersistenceService.java:322-383`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/rating/CapacityTrueUpAcceptanceCriteriaTest.java:220-280` (`acTu6FiveRungPrecedenceAndReadOnlyDryRunPreview`).

---

## 4. Explicit Unresolved Owner Decision — `NEEDS_OWNER (drg only)`

Per `DEC-034` (strict non-invention rule), **Owner Decision 8 (`TU-1`)** remains **UNRESOLVED — `drg` decision required** before altering calculator behavior or adopting production commercial defaults:

### Owner Decision 8 — `TU-1`: Tolerance Cliff vs Excess-Only & Policy Defaults (`NEEDS_OWNER (drg only)`)
- **Open Questions:**
  1. **Tolerance Cliff vs Excess-Only (`TU-1`):** Once `measuredUsage > toleranceThreshold`, should chargeable exceedance remain **cliff over contracted entitlement** (`measuredUsage - entitlement`, e.g., `113 - 100 = 13` -> shipped today at `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:171`), or switch to **excess-only above tolerance threshold** (`measuredUsage - toleranceThreshold`, e.g., `113 - 105 = 8`)?
  2. **True-Down Default:** Confirm whether `TrueDownRule.NEVER` remains the org default (with `AT_RENEWAL` opt-in per contract) or if mid-term true-down credits are ever permitted.
  3. **Backdating Policy Default:** Confirm whether `BackdatingRule.NONE` remains default with `FROM_FIRST_EXCEEDANCE` / `FROM_WINDOW_START` opt-in, and confirm whether true-up waivers require an `approval-routing` workflow (cross-referenced in [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md) `§2` row 7).
  4. **Whole-Unit Rounding Default (`OQ8-A`):** Confirm keeping `wholeUnitRounding = true` by default on `AVERAGE` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/TrueUpPolicyRule.java:40-42`).
  5. **Whole-Rule vs Per-Field Precedence (`OQ10`):** Confirm whether `CapacityTrueUpPolicyCalculator.resolveWinningPolicy` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:74-91`) stays whole-rule winner (`CLAUSE > LINE > AGREEMENT > ACCOUNT > DEFAULT`) or must be upgraded to per-field inheritance across rungs like `RenewalUpliftResolver`.
- **Current As-Built State (`6813e1dc`):** Cliff over entitlement, `TrueDownRule.NEVER`, `BackdatingRule.NONE`, `wholeUnitRounding = true`, and whole-rule 5-rung precedence are shipped and regression-tested in `CapacityTrueUpAcceptanceCriteriaTest`.
- **Disposition:** **`UNRESOLVED — NEEDS_OWNER (drg only)`** — zero policy changes implemented or invented.
