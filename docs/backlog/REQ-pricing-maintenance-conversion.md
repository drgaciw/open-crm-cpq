# Requirement Specification: Perpetual Maintenance & On-Prem-to-SaaS Conversion Pricing (`[Pricing F5]`)

**ID:** REQ-PRC-F5  
**Story:** `DRG-1026` (`[Pricing F5]` Maintenance & Conversion Pricing — Perpetual-Linked Maintenance `AC-MN-1..5` and On-Prem-to-SaaS Conversion `AC-CV-1..5`)  
**Grounded Base SHA:** `e03fdd02` (`factory/20261207-123040/integration`, including Wave 35 `W35.2` commit `fda4ce1a`)  
**Status:** Core Deterministic Calculators Implemented & Tested (`AC-MN-1..5`, `AC-CV-1..5`); **Owner Decisions 6 & 7 remain explicitly `NEEDS_OWNER (drg only)`** (per `DEC-032` non-invention rule — zero waiver routes, default percentages, or unapproved multiples invented).  
**Related:** [NFR-pricing-shared.md](./NFR-pricing-shared.md), [maintenance.md](../renewals-amendments/prereq/specs/maintenance.md), [conversions.md](../renewals-amendments/prereq/specs/conversions.md), [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md), [ADR-006](../adr/ADR-006-entities-never-at-api-boundary.md).

> **Honest Disclosures (`e03fdd02`):**
> - **Notion MCP:** Live Notion MCP sync returned `401 unauthorized` during Sprint 2; this repository file is the authoritative versioned requirement specification until Notion credentials are restored by the owner (`drg`).
> - **GitNexus:** `.gitnexus/` is absent in this isolated worker checkout (`GITNEXUS_ABSENT`); every `path:line` citation below was verified directly against `git show e03fdd02:<path>`.
> - **Standing Holds Preserved:** Authorizes zero runtime flag changes (`opencrm.pricing.ramp.enabled=false`, `opencrm.jev.*.enabled=false`, `approvals.legacy-local-read-enabled=true`).

---

## 1. Purpose & Scope

This specification formalizes testable functional requirements for the two perpetual-and-migration pricing strategies implemented in `pricing-service`:
1. **Perpetual-Linked Maintenance Pricing (`DRG-571` / `AC-MN-1..5`):** Percentage-of-perpetual-basis annual maintenance fee calculation, mid-term licence-change proration and quantity lock, renewal uplift, and fail-closed lapsed reinstatement fee calculation.
2. **On-Prem-to-SaaS Conversion Pricing (`DRG-573` / `AC-CV-1..5`):** Explicit licence-to-seat quantity mapping, `SPEND_PARITY` / `TARGET_LIST_LESS_DISCOUNT` basis resolution with zero fabricated defaults, opt-in credit stacking capped at gross annual amount by default, and deterministic SHA-256 provenance replay.

Both strategies inherit every shared invariant in [NFR-pricing-shared.md](./NFR-pricing-shared.md) (ISO 4217 `CurrencyRounding`, 100-replay determinism, single-chain RBAC, fail-closed error codes).

---

## 2. As-Built Architecture & Code Grounding (`e03fdd02`)

| Component | Responsibility | Grounded Anchor (`e03fdd02`) |
|---|---|---|
| `MaintenancePricingService` | 5-rung precedence resolution (`maintenancePercent` mandatory — never fabricates `20%`), licence-count enforcement (`MAINTENANCE_QUANTITY_MISMATCH`), mid-term proration (`92/365`), renewal uplift, fail-closed lapsed reinstatement (`REINSTATEMENT_NOT_ENABLED`, `REINSTATEMENT_LAPSE_EXCEEDED`), ISO 4217 `CurrencyRounding`, SHA-256 `traceDigest` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:41-64`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:72-180`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:241-275`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:334` |
| `ConversionPricingService` | Quantity mapping (`ratio` + `QuantityRoundingMode`), explicit basis (`SPEND_PARITY_MULTIPLE_REQUIRED`, `UNRESOLVED_BASIS`), opt-in credit stack (`UNUSED_PREPAID`, `FIXED`, `TRADE_IN_PCT_OF_BOOK`), default `capTotalCreditAtGross = true`, ISO 4217 `CurrencyRounding`, SHA-256 `traceDigest` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:39-67`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:96-152`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:205-240`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:300` |
| Maintenance design spec & fixtures | Pre-existing domain specification (`DRG-571` / `DRG-642` fixture suite) | `docs/renewals-amendments/prereq/specs/maintenance.md:13-95` |
| Conversion design spec & fixtures | Pre-existing domain specification (`DRG-573` / `DRG-640` fixture suite) | `docs/renewals-amendments/prereq/specs/conversions.md:10-110` |

---

## 3. Maintenance Acceptance Criteria (`AC-MN-1..5`)

### `AC-MN-1` — Annual Maintenance Basis & Non-Fabricated Percentage
- **Requirement:** Annual maintenance fee MUST equal `perpetualBasisUnitPrice * (maintenancePercent / 100) * quantity`, rounded to ISO 4217 minor units (`CurrencyRounding`), with `maintenancePercent` resolved explicitly from the ordered policy precedence rungs. Missing `maintenancePercent` across all rungs MUST fail closed with `422 MAINTENANCE_PERCENT_REQUIRED` (NEVER fabricating a built-in `20%`).
- **Worked Reference (`W35.2`):** `perpetualBasisUnitPrice = 2500`, `maintenancePercent = 20%`, `quantity = 64` -> `annualMaintenance = 32000.00 USD`.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:107-113`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/maintenance/MaintenancePricingServiceTest.java:395-401`.

### `AC-MN-2` — Mid-Term Licence Change Proration & Quantity-Lock Enforcement
- **Requirement:**
  1. When `recalcOnLicenceChange` is active and active perpetual quantity changes mid-term (`64 -> 80` with `92` remaining days of `365`), the prorated mid-term maintenance delta MUST be `((80 - 64) * 2500 * 0.20) * (92 / 365) = 2016.44 USD`.
  2. When submitted maintenance quantity does not match linked perpetual licence quantity, the service MUST fail closed with `422 MAINTENANCE_QUANTITY_MISMATCH`.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:44`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:136-143`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/maintenance/MaintenancePricingServiceTest.java:403-431`.

### `AC-MN-3` — Maintenance Renewal Uplift
- **Requirement:** On maintenance renewal with an explicit `maintenanceUpliftPct`, the renewed annual fee MUST apply `priorAnnualMaintenance * (1 + maintenanceUpliftPct / 100)` rounded via `CurrencyRounding` and record the winning `FieldSource` rung.
- **Worked Reference (`W35.2`):** `32000.00 * 1.05 = 33600.00 USD`.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:119-128`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/maintenance/MaintenancePricingServiceTest.java:433-442`.

### `AC-MN-4` — Fail-Closed Default-OFF Reinstatement on Lapsed Maintenance
- **Requirement:** When a perpetual maintenance line has lapsed (`lapsedDays > 0`) and `reinstatementPolicy` is absent or disabled (the mandatory default), evaluation MUST fail closed with `422 REINSTATEMENT_NOT_ENABLED`.
- **Worked Reference (`W35.2`):** Lapsed `90` days with default-OFF policy -> `422 REINSTATEMENT_NOT_ENABLED`.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:45`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:260-264`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/maintenance/MaintenancePricingServiceTest.java:444-451`.

### `AC-MN-5` — Opt-In Reinstatement Back-Maintenance, Fee & Max-Lapse Guard
- **Requirement:**
  1. When reinstatement is explicitly enabled with parameters, back-maintenance (`annualMaintenance * lapsedDays / 365`) plus reinstatement fee (`backMaintenance * feePct / 100`) MUST be computed with ISO 4217 rounding and added to the new annual maintenance total.
  2. When `lapsedDays > maxLapseDays`, evaluation MUST fail closed with `422 REINSTATEMENT_LAPSE_EXCEEDED`.
- **Worked Reference (`W35.2`):** `annualMaintenance = 32000.00`, `lapsedDays = 90`, `feePct = 10%` -> back-maintenance `7890.41`, fee `789.04`, reinstatement total `8679.45`, combined total `40679.45 USD`; exceeding `maxLapseDays` -> `422 REINSTATEMENT_LAPSE_EXCEEDED`.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:46-47`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:265-275`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/maintenance/MaintenancePricingServiceTest.java:453-472`.

---

## 4. On-Prem-to-SaaS Conversion Acceptance Criteria (`AC-CV-1..5`)

### `AC-CV-1` — Explicit Quantity Mapping & Rounding
- **Requirement:** Converting perpetual licences to SaaS seats MUST apply an explicit mapping ratio and `QuantityRoundingMode` (default `HALF_UP`), failing closed with `422 QUANTITY_MAPPING_REQUIRED` when mapping inputs are missing.
- **Worked Reference (`W35.2`):** `100` perpetual licences x ratio `1.6` -> `160` SaaS seats.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:41`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:87`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:280`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/conversion/ConversionPricingServiceTest.java:399-408`.

### `AC-CV-2` — `SPEND_PARITY` Calculation & Non-Fabricated Multiple
- **Requirement:** Under `ConversionBasis.SPEND_PARITY`, gross annual SaaS price MUST equal `priorAnnualMaintenanceSpend * spendParityMultiple` with derived `effectiveAnnualUnitPrice = grossAnnualAmount / targetQuantity` (scale `4`, `HALF_UP`) and monthly equivalent (`effectiveAnnualUnitPrice / 12` rounded via `CurrencyRounding`). Missing or non-positive `spendParityMultiple` MUST fail closed with `422 SPEND_PARITY_MULTIPLE_REQUIRED` (NEVER inventing `2.5x`).
- **Worked Reference (`W35.2`):** `priorAnnualMaintenanceSpend = 20000`, `spendParityMultiple = 2.5`, `targetQuantity = 160` -> `grossAnnualAmount = 50000.00`, `effectiveAnnualUnitPrice = 312.5000`, monthly `26.04 USD`.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:42`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:104-120`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/conversion/ConversionPricingServiceTest.java:399-418`.

### `AC-CV-3` — Explicit Conversion Basis & Target List Price Fail-Closed Check
- **Requirement:** Omitting the conversion pricing basis or omitting `targetListUnitPrice` / required basis inputs MUST fail closed with `422 UNRESOLVED_BASIS`; the engine MUST never silently substitute a fallback basis or price.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:43`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:96`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:113-126`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/conversion/ConversionPricingServiceTest.java:420-428`.

### `AC-CV-4` — Opt-In Credit Stack & Default Gross Cap
- **Requirement:**
  1. Credit entries (`UNUSED_PREPAID`, `FIXED`, `TRADE_IN_PCT_OF_BOOK`) MUST be opt-in (default empty) and evaluated deterministically in ISO 4217 minor units.
  2. Individual credit caps (e.g., `min(40% * 10000, 3500) = 3500`) MUST be enforced before summing the credit stack.
  3. By default (`capTotalCreditAtGross == null || true`), total applied credit MUST be capped at `grossAnnualAmount`, recording any excess as `unusedCredit` so `netAnnualAmount >= 0`.
- **Worked Reference (`W35.2`):** `grossAnnualAmount = 50000.00`, credits `5000 + min(40% * 10000, 3500) = 8500.00` -> `netAnnualAmount = 41500.00 USD`; when requested credits exceed gross, `capTotalCreditAtGross` clamps applied credit at gross and reports `unusedCredit`.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:147-196`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:205-240`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/conversion/ConversionPricingServiceTest.java:430-457`.

### `AC-CV-5` — 100-Replay Determinism & ISO 4217 Currency Rounding Parity
- **Requirement:** Repeated evaluation of identical conversion (and maintenance) inputs MUST produce byte-identical monetary outputs and identical SHA-256 `traceDigest` across 100 replays and across ISO 4217 `0`-, `2`-, and `3`-decimal currencies (`JPY`, `USD`, `KWD`).
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:52-65`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:300`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/conversion/ConversionPricingServiceTest.java:355-395`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/maintenance/MaintenancePricingServiceTest.java:350-382`.

---

## 5. Explicit Unresolved Owner Decisions — `NEEDS_OWNER (drg only)`

Per `DEC-032` (strict non-invention rule), the following **2 owner decisions** remain explicitly open and MUST be decided solely by **`drg`** before adopting org-wide policy defaults or building waiver-approval workflows:

### Owner Decision 6 — Maintenance Reinstatement Policy & Fee Waiver Governance (`NEEDS_OWNER (drg only)`)
- **Open Questions:**
  1. Should production tenants adopt a standard `reinstatementPolicy` (back-maintenance calculation basis, penalty percentage, and `maxLapseDays` ceiling), or keep reinstatement disabled per contract unless explicitly enabled?
  2. Which approver role and materiality threshold (if any) may waive a reinstatement fee or exceed `maxLapseDays` (cross-referenced in [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md) `§2` row 8 and [maintenance.md](../renewals-amendments/prereq/specs/maintenance.md) lines `85-95`)?
- **Current As-Built State (`e03fdd02`):** Reinstatement defaults OFF (`422 REINSTATEMENT_NOT_ENABLED`); no waiver approval endpoint exists.
- **Disposition:** **`NEEDS_OWNER (drg only)`** — zero default policy or waiver bypass invented.

### Owner Decision 7 — Conversion Credit Stacking Defaults & Approval Thresholds (`NEEDS_OWNER (drg only)`)
- **Open Questions:**
  1. Which conversion pricing bases (`SPEND_PARITY`, `TARGET_LIST_LESS_DISCOUNT`) and credit types (`UNUSED_PREPAID`, `FIXED`, `TRADE_IN_PCT_OF_BOOK`) are permitted as standard commercial offerings, and may `capTotalCreditAtGross=false` (net-negative / cash-refund credit) ever be enabled?
  2. What credit-amount or credit-percentage threshold requires approval, and which Entra role (`DEAL_DESK`, `SALES_VP`, `CFO`) owns conversion credit approval (cross-referenced in [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md) `§2` row 6 and [conversions.md](../renewals-amendments/prereq/specs/conversions.md) lines `98-110`)?
- **Current As-Built State (`e03fdd02`):** Credits are opt-in (default empty), `capTotalCreditAtGross` defaults `true`, and zero `approval-routing` trigger is wired for conversion credits.
- **Disposition:** **`NEEDS_OWNER (drg only)`** — zero default multiples, credit caps, or approval roles invented.
