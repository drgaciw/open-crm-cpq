# Requirement Specification: Floor Price Calculator (`[Pricing F11]`)

- **ID:** REQ-PRC-F11
- **Story:** `DRG-1032` (`[Pricing F11]` Floor Price Calculator; Dec 11 approved story code `BC-03-17`)
- **Grounded Base SHA:** `67f1e7c5b` (`origin/main`)
- **Status:** `Proposed (design only — BC-03-17 assigned; ZERO floor calculator code on main; Decision 11 & separate implementation issue NEEDS_OWNER (drg only))`
- **Story Code Resolution:** Dec 11 approved story code `BC-03-17` is the Floor Price Calculator design code; `BC-03-16` remains allocated in Linear to `DRG-943` (`BC-03-16 Attribute waterfall steps to priced lines and make metadata explicit`) — see `§1`.
- **Related:** [NFR-pricing-shared.md](./NFR-pricing-shared.md), [REQ-pricing-margin-guidance.md](./REQ-pricing-margin-guidance.md), [REQ-pricing-multicurrency-fx.md](./REQ-pricing-multicurrency-fx.md), [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md).

> **Honest Disclosures (`67f1e7c5b`):**
> - **ZERO Floor Calculator Code on `main` / `67f1e7c5b`:** This document is a design specification only. No floor price calculator class, service, Flyway migration, `ADR-017` edge, or REST endpoint exists in `pricing-service` (or any other service) on `67f1e7c5b`, and none may be built until **`drg`** signs off all seven Decision 11 parameters and opens a dedicated implementation issue.
> - **Illustrative Examples Strictly Nonbinding:** Every worked number in `§3`–`§4` (including the illustrative `USD 55.00` cost / `25%` minimum example from Dec 11 `A8` `T18`–`T19`) is illustrative only and adopts zero production floor, markup, FX buffer, or exception policy, nor does it impose an illustrative floor across products.
> - **Notion MCP:** Live Notion MCP sync returned `401 unauthorized` during Sprint 2; this repository file is the authoritative versioned requirement specification until Notion credentials are restored by the owner (`drg`).
> - **Standing Holds Preserved:** Authorizes zero runtime flag changes (`opencrm.pricing.ramp.enabled=false`, `opencrm.jev.*.enabled=false`, `opencrm.pricing.ssp.enabled=false`, `opencrm.pricing.release-check.enabled=false`, `opencrm.pricing.pooling.enabled=false`, `opencrm.contract.minimum-spend.enabled=false`, `approvals.legacy-local-read-enabled=true`), zero `ADR-017` edges, and zero tracker edits.

---

## 1. Story Code Resolution & Linear Tracking Hygiene

- **Resolved Collision (`BC-03-17` vs. `BC-03-16`):** The Notion pricing feature inventory previously listed `BC-03-16` for the Floor Price Calculator (`[Pricing F11]`), colliding with Linear **`DRG-943`** (`BC-03-16 Attribute waterfall steps to priced lines and make metadata explicit`). Per the Dec 11 design resolution, **`BC-03-17`** is the approved story code for the Floor Price Calculator design (`DRG-1032`), while **`BC-03-16`** remains allocated to **`DRG-943`** (waterfall attribution).
- **Separate Implementation Issue Gate (`NEEDS_OWNER (drg only)`):** Before any implementation PR is opened, **`drg`** must:
  1. Resolve all seven Finance **Decision 11** parameters and exception authority (`§5`).
  2. Open a dedicated implementation Linear issue linked to `DRG-1032` (`BC-03-17`) and the resolved Decision 11 parameters.

---

## 2. Existing Foundations vs. Unbuilt Calculator Baseline (`67f1e7c5b`)

**Zero floor price calculator code exists on `67f1e7c5b`.** The future calculator will compose the following already-shipped primitives rather than duplicating cost, margin, or FX storage:

| Existing Foundation | Current Shipped Capability (`67f1e7c5b`) | Grounded Anchor (`67f1e7c5b`) |
|---|---|---|
| Server-side Finance Cost Basis (`BC-03-13` / `DRG-526`) | Append-only cost rows resolved via `CostBasisLookup` / `JpaCostBasisLookup` by `(productExternalId, effectiveOn, pricedOn)`; enforces freshness (two-quarter staleness check), single unit & currency, scale-4 sum, and fails closed (`Optional.empty()`) on missing/stale/mixed cost | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/cost/CostBasisLookup.java:6-30`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/cost/JpaCostBasisLookup.java:43-98` |
| Cost-Basis Margin Evaluator (`BC-03-13`) | Evaluates `(net - cost) / net` strictly from server-side `CostBasisLookup` (never client-supplied costs); emits fail-closed codes `MARGIN_COST_MISSING`, `MARGIN_COST_CURRENCY_MISMATCH`, `MARGIN_NET_NOT_POSITIVE`, `MARGIN_NOT_APPLICABLE_ZERO_NET` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/margin/CostBasisMarginEvaluator.java:48-90` |
| Observe-Only Margin Guidance (`[Pricing F10]` / `DRG-1023`) | Evaluates line gross margin against effective-dated guidance bands `(floorPct, targetPct, ceilingPct)` at `MARGIN_SCALE = 4` (`HALF_UP`) without mutating unit price | `docs/backlog/REQ-pricing-margin-guidance.md:16-89`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:34`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:207-237` |
| Cost-Basis Margin Governance & Scope (`[Pricing F13]` / `DRG-1025`) | Optional DRL floor (`< 0.35` when `opencrm.pricing.margin.source=cost-basis`) routing to `DEAL_DESK` with `MARGIN_BELOW_FLOOR`; `MarginFloorScope` scopes the 35% floor to SaaS/support/on-prem subscription and excludes `HARDWARE` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/margin/MarginGovernance.java:40-155`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/margin/MarginFloorScope.java:26-41`, `docs/plans/drg-1025-pricing-approver-threshold-matrix.md:33-34` |
| Effective-Dated FX Rates & ISO 4217 Rounding (`[Pricing F3]` / `DRG-1028`) | Manual scale-8 `CurrencyRate` persistence (`409 CURRENCY_RATE_OVERLAP`, `404` on missing `asOf` rate) and ISO 4217 minor-unit `CurrencyRounding` (`HALF_UP` default) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRateService.java:23-85`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRounding.java:10-66`, `docs/backlog/REQ-pricing-multicurrency-fx.md:24-59` |

---

## 3. Proposed Floor Price Calculator Formula (Target Specification)

All calculations MUST use deterministic `BigDecimal` arithmetic (zero `double`/`float`), satisfy `NFR-pricing-shared.md`, and fail closed whenever cost basis (`CostBasisLookup`) or FX rate (`CurrencyRateService`) is missing or stale.

1. **Guidance Floor (target margin floor):**
   ```text
   guidanceFloor = unitCost / (1 - floorMargin)
   ```
   - Domain invariant: `unitCost >= 0` and `0 <= floorMargin < 1` (division by `0` when `floorMargin >= 1` MUST fail closed).
   - **Exact comparison before display rounding (Dec 11 `A8` `T19`):** Floor compliance MUST be evaluated using exact unrounded arithmetic (`unitPrice * (1 - floorMargin) >= unitCost`, equivalently `(unitPrice - unitCost) / unitPrice >= floorMargin`) **before** any display rounding. A price whose exact margin is strictly below `floorMargin` MUST fail even if its displayed margin rounds up to `floorMargin`.
   - **General `HALF_UP` display vs. minimum compliant whole-cent quoting:** General displayed margins and monetary totals follow `RoundingMode.HALF_UP` (`CurrencyRounding` ISO 4217 minor units), whereas deriving the **minimum compliant price in whole currency minor units** (e.g., whole USD cents) requires rounding **up** (`RoundingMode.CEILING` to minor units) so the quoted minor-unit price satisfies the exact unrounded floor (`unitCost / (1 - floorMargin)`). Intermediate unit-floor reporting uses scale 6 (`RoundingMode.HALF_UP`), without relaxing the exact compliance boundary.
2. **Absolute Floor (hard minimum markup floor):**
   ```text
   absoluteFloor = unitCost * (1 + minMarkup)
   ```
   - Domain invariant: `unitCost >= 0` and `minMarkup >= 0`.
   - Exact compliance (`unitPrice >= absoluteFloor`) is likewise evaluated before display rounding, and any whole-minor-unit compliant floor rounds up (`RoundingMode.CEILING`) rather than admitting a rounded-down shortfall.
3. **Quote-Currency Floor Conversion (when quote currency differs from cost-basis currency):**
   ```text
   quoteCurrencyFloor = floor * rate(asOf) * (1 + fxBuffer)
   ```
   - `rate(asOf)` MUST resolve from the effective-dated scale-8 FX store (`CurrencyRateService.getRate`, failing closed on missing rate — never substituting `1.0`).
   - Final general display/line-total amounts round via ISO 4217 `CurrencyRounding` (`HALF_UP` default), distinct from minimum compliant minor-unit floor enforcement (`CEILING`).
   - Exact `fxBuffer` value and `asOf` rate date convention are gated on **Decision 11** (`§5`) and **`FX-1`** ([REQ-pricing-multicurrency-fx.md](./REQ-pricing-multicurrency-fx.md)).

---

## 4. Testable Acceptance Criteria (`AC-FL-1..5` — Target Spec, Blocked on Decision 11)

### `AC-FL-1` — Guidance Floor Arithmetic, Exact Pre-Display Comparison & Whole-Cent Boundary (`T19`)
- **Inputs (illustrative, nonbinding):** Server-side `unitCost = USD 55.00`, illustrative minimum `floorMargin = 0.25` (`25%`).
- **Expected Outputs:**
  - Exact unrounded threshold: `guidanceFloor = 55.00 / (1 - 0.25) = 73.333333...` (`73.333333` at intermediate scale 6, `RoundingMode.HALF_UP`).
  - **Minimum compliant whole-cent price:** If quoted in whole cents (USD minor units), compliance requires at least **`$73.34`** (`RoundingMode.CEILING` to minor units; exact margin `(73.34 - 55.00) / 73.34 = 0.250068... >= 0.25`).
  - **Whole-cent shortfall fails despite rounded display:** **`$73.33` FAILS** exact pre-display comparison (`73.33 * 0.75 = 54.9975 < 55.00`; exact margin `0.2499659... < 0.25`), even though its displayed margin rounds to `25%` (`25.00%`) under general `HALF_UP` display rounding.
  - Distinguishes general `HALF_UP` display/total rounding from minimum compliant minor-unit enforcement (`CEILING`).
- **Status:** Target specification (`0` code on `67f1e7c5b`; blocked on Decision 11 & separate implementation issue).

### `AC-FL-2` — Discount Separation (`T18`), Positive Denominator & Guidance Breach Routing (`A8` / `T19`)
- **Inputs (illustrative, nonbinding):**
  - `T18` discount separation: `$100.00` list → `$80.00` agreement → `$72.00` net.
  - Floor evaluation: Server-side `unitCost = USD 55.00`, illustrative `floorMargin = 0.25`, proposed line net unit price `USD 70.00`.
- **Expected Outputs:**
  - **Total erosion vs. discretionary discount (`T18`):** `$100 → $80 → $72` yields **`28%` total erosion from list** (`(100 - 72) / 100 = 0.2800`) and **`10%` discretionary discount on the eligible agreement base** (`(80 - 72) / 80 = 0.1000`). Both discount and margin ratios MUST require a **positive denominator or return an explicit non-applicable (`N/A`) result** (e.g., `MARGIN_NOT_APPLICABLE_ZERO_NET` / `MARGIN_NET_NOT_POSITIVE`).
  - **Guidance breach routing (`A8`):** Computed margin `(70.00 - 55.00) / 70.00 = 0.2143` (scale 4, `RoundingMode.HALF_UP`) is strictly below `0.25` (`BELOW_FLOOR`). Under Dec 11 `A8`, **BC-03 supplies floor and margin facts**, **BC-04 combines the union of required approvals per period**, and a **guidance-floor breach MUST route to Deal Desk** (`[Pricing F13]`, [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md) `§2` rows 2–3; observe-only guidance semantics in [REQ-pricing-margin-guidance.md](./REQ-pricing-margin-guidance.md) `§3` `AC-MG-1`, `AC-MG-6`).
- **Status:** Target specification (`0` code on `67f1e7c5b`; blocked on Decision 11 & separate implementation issue).

### `AC-FL-3` — Per-Period Independence & Quote-Level Floor Roll-Up Rule (`A8` / `T19`)
- **Requirement:** Guidance floors, absolute floors, and ceiling breaches MUST be evaluated **independently per period**, with **BC-03 supplying facts and BC-04 combining the union of required approvals per period**. **No higher-margin line (or period) may mask or hide a failing period.** By default, the quote-level floor MUST be the exact sum of the extended line floors (`sum(lineFloor * quantity)`) unless **`drg`** explicitly adopts a quote-level summary roll-up rule under Decision 11 (without relaxing per-period failure visibility).
- **Status:** Target specification (`0` code on `67f1e7c5b`; blocked on Decision 11 & separate implementation issue).

### `AC-FL-4` — Strict Server-Side Cost Basis Authority & No Placeholder/Missing Cost Pass (`BC-03-13` / `A8` / `T19`)
- **Requirement:** Every `unitCost` input to the floor calculator MUST be loaded strictly from the server-side Finance cost basis (`BC-03-13`: `backend/services/pricing-service/src/main/java/com/opencrm/pricing/cost/CostBasisLookup.java:22-29`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/cost/JpaCostBasisLookup.java:53-98`) and NEVER accepted from client request payloads, and hosting or support costs MUST never be double-counted. **A placeholder or missing cost cannot pass** (nor a stale, mixed-unit, or mixed-currency cost): the calculator MUST fail closed rather than substituting a zero or placeholder cost.
- **Status:** Target specification (`0` code on `67f1e7c5b`; blocked on Decision 11 & separate implementation issue).

### `AC-FL-5` — Two-Tier Floor Separation (Mandatory Guidance Routing vs. Absolute-Floor Block, `A8`)
- **Requirement:** Under Dec 11 `A8`, **BC-03 supplies floor facts and BC-04 combines the union of required approvals per period**, strictly distinguishing two separate floor tiers:
  1. **Below `guidanceFloor` (and at or above `absoluteFloor`):** Mandatory routing to **`DEAL_DESK`** approval (`[Pricing F13]`, `docs/plans/drg-1025-pricing-approver-threshold-matrix.md:33`).
  2. **Below `absoluteFloor`:** **Blocks by default unless an independently authorized exception applies** (exact non-delegable exception authority / Entra role — e.g., `CFO`-only — and exception mechanics remain **`NEEDS_OWNER (drg only)`** under Decision 11 item 6 and `DRG-1025` `§2` row 3 & `§3` Decision 2).
- **Status:** Target specification (`0` code on `67f1e7c5b`; blocked on Decision 11 & separate implementation issue).

---

## 5. Explicit Unresolved Owner Decisions — `NEEDS_OWNER (drg only)`

Per `DEC-034` / `DEC-030` (strict non-invention rule), **ZERO** numeric floor percentages, markup ratios, FX buffers, hardware exclusions, or exception-authority roles are adopted in this document. While Dec 11 `A8` settles the structural enforcement contract (guidance breach routes to Deal Desk; absolute-floor breach blocks unless independently authorized; BC-03 supplies facts and BC-04 combines approvals per period), all seven parameters and exception authority below remain **strictly UNRESOLVED** until **`drg`** signs off:

### Decision 11 — Floor Price Calculator Parameters & Exception Authority (`NEEDS_OWNER (drg only)`)
1. **Numeric `floorMargin`:** Exact guidance-floor margin percentage(s) (`0 <= floorMargin < 1`).
2. **Numeric `minMarkup`:** Exact absolute-floor minimum markup percentage(s) (`minMarkup >= 0`).
3. **Numeric `fxBuffer` & FX Rate Date:** Exact FX volatility buffer percentage and governing `asOf` date for `rate(asOf)` (coordinated with `FX-1` in [REQ-pricing-multicurrency-fx.md](./REQ-pricing-multicurrency-fx.md)).
4. **Per-Deployment-Model Values:** Whether `floorMargin` and `minMarkup` vary by deployment model (`SAAS_*`, `ONPREM_*`, `SUPPORT_*` / `MAINTENANCE`, `HYBRID_*`, `PROFESSIONAL_SERVICES`).
5. **Pass-Through Hardware Rule:** Whether `HARDWARE` remains excluded (as in `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/margin/MarginFloorScope.java:8-9`, `14`) or receives a separate lower floor/markup schedule.
6. **Absolute-Floor Exception Authority:** Which Entra role holds independent, non-delegable authority to authorize an exception to the mandatory `absoluteFloor` block (and exact exception-granting mechanics, coordinated with `DRG-1025` `§3` Decision 2; settled `A8` routing for `guidanceFloor` → Deal Desk and default blocking for `absoluteFloor` remain mandatory).
7. **Quote-Level Roll-Up Rule:** Confirm strict sum-of-line-floors (`AC-FL-3` default) vs. a quote-level summary roll-up rule (without ever allowing a higher-margin line or period to mask a failing period).

### Tracking Hygiene
1. **Story Code Assigned (Resolved — Dec 11):** **`BC-03-17`** is the approved floor calculator design code (`DRG-1032`), replacing the colliding Notion `BC-03-16` reference; **`BC-03-16`** remains allocated in Linear to **`DRG-943`** (waterfall attribution).
2. **Dedicated Implementation Linear Issue (`NEEDS_OWNER (drg only)`):** Open the separate implementation ticket once all seven Decision 11 parameters and exception authority are resolved by **`drg`**, and link it to `DRG-1032` (`BC-03-17`).
