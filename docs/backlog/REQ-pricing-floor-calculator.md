# Requirement Specification: Floor Price Calculator (`[Pricing F11]`)

**ID:** REQ-PRC-F11  
**Story:** `DRG-1032` (`[Pricing F11]` Floor Price Calculator)  
**Grounded Base SHA:** `6813e1dc` (`factory/20261207-123040/integration`)  
**Status:** `Proposed (spec only — ZERO floor calculator code on main; Decision 11 & story code NEEDS_OWNER (drg only))`  
**Story Code Collision Warning:** Notion backlog code `BC-03-16` collides with Linear `DRG-943` (`BC-03-16 Attribute waterfall steps to priced lines and make metadata explicit`) — see `§1`.  
**Related:** [NFR-pricing-shared.md](./NFR-pricing-shared.md), [REQ-pricing-margin-guidance.md](./REQ-pricing-margin-guidance.md), [REQ-pricing-multicurrency-fx.md](./REQ-pricing-multicurrency-fx.md), [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md).

> **Honest Disclosures (`6813e1dc`):**
> - **ZERO Floor Calculator Code on `main` / `6813e1dc`:** This document is a specification only. No floor price calculator class, service, Flyway migration, or REST endpoint exists in `pricing-service` (or any other service) on `6813e1dc`, and none may be built until **`drg`** signs off Decision 11 and assigns a non-colliding story code & implementation issue.
> - **Notion MCP:** Live Notion MCP sync returned `401 unauthorized` during Sprint 2; this repository file is the authoritative versioned requirement specification until Notion credentials are restored by the owner (`drg`).
> - **GitNexus:** `.gitnexus/` is absent in this isolated worker checkout (`GITNEXUS_ABSENT`); every `path:line` citation below was verified directly against `git show 6813e1dc:<path>`.
> - **Standing Holds Preserved:** Authorizes zero runtime flag changes (`opencrm.pricing.ramp.enabled=false`, `opencrm.jev.*.enabled=false`, `approvals.legacy-local-read-enabled=true`).

---

## 1. Story Code Collision & Linear Tracking Hygiene (`NEEDS_OWNER (drg only)`)

- **Confirmed Collision:** The Notion pricing feature inventory references `BC-03-16` for the Floor Price Calculator (`[Pricing F11]`), but `BC-03-16` is **already allocated in Linear to `DRG-943`** (`BC-03-16 Attribute waterfall steps to priced lines and make metadata explicit`).
- **Required Owner Action (`NEEDS_OWNER (drg only)`):** Before any implementation PR is opened, **`drg`** must:
  1. Assign a non-colliding backlog story code (e.g., `BC-03-xx`) for the Floor Price Calculator.
  2. Open a dedicated implementation Linear issue linked to `DRG-1032` and the resolved Decision 11 parameters.

---

## 2. Existing Foundations vs. Unbuilt Calculator Baseline (`6813e1dc`)

**Zero floor price calculator code exists on `6813e1dc`.** The future calculator will compose the following already-shipped primitives rather than duplicating cost, margin, or FX storage:

| Existing Foundation | Current Shipped Capability (`6813e1dc`) | Grounded Anchor (`6813e1dc`) |
|---|---|---|
| Server-side Finance Cost Basis (`BC-03-13` / `DRG-526`) | Append-only cost rows resolved via `CostBasisLookup` / `JpaCostBasisLookup` by `(productExternalId, effectiveOn, pricedOn)`; enforces freshness (two-quarter staleness check), single unit & currency, scale-4 sum, and fails closed (`Optional.empty()`) on missing/stale/mixed cost | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/cost/CostBasisLookup.java:6-30`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/cost/JpaCostBasisLookup.java:43-98` |
| Cost-Basis Margin Evaluator (`BC-03-13`) | Evaluates `(net - cost) / net` strictly from server-side `CostBasisLookup` (never client-supplied costs); emits fail-closed codes `MARGIN_COST_MISSING`, `MARGIN_COST_CURRENCY_MISMATCH`, `MARGIN_NET_NOT_POSITIVE`, `MARGIN_NOT_APPLICABLE_ZERO_NET` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/margin/CostBasisMarginEvaluator.java:48-90` |
| Observe-Only Margin Guidance (`[Pricing F10]` / `DRG-1023`) | Evaluates line gross margin against effective-dated guidance bands `(floorPct, targetPct, ceilingPct)` at `MARGIN_SCALE = 4` (`HALF_UP`) without mutating unit price | `docs/backlog/REQ-pricing-margin-guidance.md:16-89`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:103-125` |
| Cost-Basis Margin Governance & Scope (`[Pricing F13]` / `DRG-1025`) | Optional DRL floor (`< 0.35` when `opencrm.pricing.margin.source=cost-basis`) routing to `DEAL_DESK` with `MARGIN_BELOW_FLOOR`; `MarginFloorScope` currently scopes the 35% floor to SaaS/support and excludes `HARDWARE` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/margin/MarginGovernance.java:39-152`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/margin/MarginFloorScope.java:26-41`, `docs/plans/drg-1025-pricing-approver-threshold-matrix.md:33-34` |
| Effective-Dated FX Rates & ISO 4217 Rounding (`[Pricing F3]` / `DRG-1028`) | Manual scale-8 `CurrencyRate` persistence (`409 CURRENCY_RATE_OVERLAP`, `404` on missing `asOf` rate) and ISO 4217 minor-unit `CurrencyRounding` (`HALF_UP` default) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRateService.java:23-85`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRounding.java:10-64`, `docs/backlog/REQ-pricing-multicurrency-fx.md:26-57` |

---

## 3. Proposed Floor Price Calculator Formula (Target Specification)

All calculations MUST use deterministic `BigDecimal` arithmetic (zero `double`/`float`), satisfy `NFR-pricing-shared.md`, and fail closed whenever cost basis (`CostBasisLookup`) or FX rate (`CurrencyRateService`) is missing or stale.

1. **Guidance Floor (target margin floor):**
   ```text
   guidanceFloor = unitCost / (1 - floorMargin)
   ```
   - Domain invariant: `unitCost >= 0` and `0 <= floorMargin < 1` (division by `0` when `floorMargin >= 1` MUST fail closed).
   - Intermediate unit-floor precision: scale 6, `RoundingMode.HALF_UP` (preserving exact margin at floor to scale 4).
2. **Absolute Floor (hard minimum markup floor):**
   ```text
   absoluteFloor = unitCost * (1 + minMarkup)
   ```
   - Domain invariant: `unitCost >= 0` and `minMarkup >= 0`.
3. **Quote-Currency Floor Conversion (when quote currency differs from cost-basis currency):**
   ```text
   quoteCurrencyFloor = floor * rate(asOf) * (1 + fxBuffer)
   ```
   - `rate(asOf)` MUST resolve from the effective-dated scale-8 FX store (`CurrencyRateService.getRate`, failing closed on missing rate — never substituting `1.0`).
   - Final display/line-total amounts round via ISO 4217 `CurrencyRounding` (`HALF_UP` default).
   - Exact `fxBuffer` value and `asOf` rate date convention are gated on **Decision 11** (`§5`) and **`FX-1`** ([REQ-pricing-multicurrency-fx.md](./REQ-pricing-multicurrency-fx.md)).

---

## 4. Testable Acceptance Criteria (`AC-FL-1..5` — Target Spec, Blocked on Decision 11)

### `AC-FL-1` — Guidance Floor Arithmetic & Exact Margin-at-Floor Verification
- **Inputs:** Server-side `unitCost = 55.00`, `floorMargin = 0.25` (`25%`).
- **Expected Outputs:**
  - `guidanceFloor = 55.00 / (1 - 0.25) = 73.333333` (scale 6, `RoundingMode.HALF_UP`).
  - Margin evaluated at the guidance floor: `(73.333333 - 55.00) / 73.333333 = 0.2500` (scale 4, `RoundingMode.HALF_UP`).
- **Status:** Target specification (`0` code on `6813e1dc`; blocked on Decision 11).

### `AC-FL-2` — Net Below Guidance Floor Classification & Governance Routing
- **Inputs:** Server-side `unitCost = 55.00`, `floorMargin = 0.25`, proposed line net unit price `70.00`.
- **Expected Outputs:**
  - Computed margin: `(70.00 - 55.00) / 70.00 = 0.2143` (scale 4, `RoundingMode.HALF_UP`), which is strictly below `0.2500` (`BELOW_FLOOR`).
  - Line is flagged as below floor and routed per `[Pricing F13]` ([drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md) `§2` rows 2–3) and observe-only guidance semantics ([REQ-pricing-margin-guidance.md](./REQ-pricing-margin-guidance.md) `§3` `AC-MG-1`, `AC-MG-6`).
  - Whether a floor breach **blocks submission vs. routes for approval** is explicitly **`NEEDS_OWNER (drg only)`** (Decision 11).
- **Status:** Target specification (`0` code on `6813e1dc`; blocked on Decision 11).

### `AC-FL-3` — Quote-Level Floor Roll-Up Rule
- **Requirement:** By default, the quote-level floor MUST be the exact sum of the extended line floors (`sum(lineFloor * quantity)`) so a high-margin line cannot silently mask a below-floor line unless **`drg`** explicitly adopts a quote-level blended margin rule under Decision 11.
- **Status:** Target specification (`0` code on `6813e1dc`; blocked on Decision 11).

### `AC-FL-4` — Strict Server-Side Cost Basis Authority (`BC-03-13`)
- **Requirement:** Every `unitCost` input to the floor calculator MUST be loaded strictly from the server-side Finance cost basis (`BC-03-13`: `backend/services/pricing-service/src/main/java/com/opencrm/pricing/cost/CostBasisLookup.java:22-29`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/cost/JpaCostBasisLookup.java:53-98`) and NEVER accepted from client request payloads. When the cost basis is missing, stale, or mixes units/currencies, the calculator MUST fail closed rather than substituting a zero or placeholder cost.
- **Status:** Target specification (`0` code on `6813e1dc`; blocked on Decision 11).

### `AC-FL-5` — Two-Tier Floor Separation (Guidance Floor vs. Absolute Floor)
- **Requirement:** The calculator MUST distinguish two separate floor thresholds:
  1. **Below `guidanceFloor` (and at or above `absoluteFloor`):** Routes to `DEAL_DESK` approval (`[Pricing F13]`, `docs/plans/drg-1025-pricing-approver-threshold-matrix.md:33`).
  2. **Below `absoluteFloor`:** Requires **owner-level, non-delegable approval** (hard-stop / executive exception path; exact role restriction — e.g., `CFO`-only vs. hard block — and non-delegation mechanics are gated on Decision 11 and `DRG-1025` `§2` row 3 & `§3` Decision 2).
- **Status:** Target specification (`0` code on `6813e1dc`; blocked on Decision 11).

---

## 5. Explicit Unresolved Owner Decisions — `NEEDS_OWNER (drg only)`

Per `DEC-034` / `DEC-030` (strict non-invention rule), **ZERO** numeric floor percentages, markup ratios, FX buffers, hardware exclusions, or approver roles are adopted in this document. All of the following remain **strictly UNRESOLVED** until **`drg`** signs off:

### Decision 11 — Floor Price Calculator Parameters & Governance Policy (`NEEDS_OWNER (drg only)`)
1. **Numeric `floorMargin`:** Exact guidance-floor margin percentage(s) (`0 <= floorMargin < 1`).
2. **Numeric `minMarkup`:** Exact absolute-floor minimum markup percentage(s) (`minMarkup >= 0`).
3. **Numeric `fxBuffer` & FX Rate Date:** Exact FX volatility buffer percentage and governing `asOf` date for `rate(asOf)` (coordinated with `FX-1` in [REQ-pricing-multicurrency-fx.md](./REQ-pricing-multicurrency-fx.md)).
4. **Per-Deployment-Model Values:** Whether `floorMargin` and `minMarkup` vary by deployment model (`SAAS_*`, `ONPREM_*`, `SUPPORT_*` / `MAINTENANCE`, `HYBRID_*`, `PROFESSIONAL_SERVICES`).
5. **Pass-Through Hardware Rule:** Whether `HARDWARE` remains excluded (as in `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/margin/MarginFloorScope.java:8-9`, `14`) or receives a separate lower floor/markup schedule.
6. **Block vs. Route Semantics:** Whether crossing `guidanceFloor` routes vs. warns, whether crossing `absoluteFloor` hard-blocks (`BLOCKED`) or permits an owner-level non-delegable exception, and which Entra role holds non-delegable authority (coordinated with `DRG-1025` `§3` Decision 2).
7. **Quote-Level Roll-Up Rule:** Confirm strict sum-of-line-floors (`AC-FL-3` default) vs. allowing blended quote-level margin offset.

### Tracking Hygiene (`NEEDS_OWNER (drg only)`)
1. **Non-Colliding Story Code:** Assign a new backlog code replacing Notion `BC-03-16` (which collides with Linear `DRG-943`).
2. **Dedicated Implementation Linear Issue:** Open the implementation ticket once Decision 11 is resolved and link it to `DRG-1032`.
