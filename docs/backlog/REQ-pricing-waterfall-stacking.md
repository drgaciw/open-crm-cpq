# Requirement Specification: Pricing Waterfall & Adjustment Stacking (`[Pricing F1]`)

**ID:** REQ-PRC-F1  
**Story:** `DRG-1030` (`[Pricing F1]` Pricing Waterfall — Stage Ordering, Compounding Math & Adjustment Stacking Rules)  
**Grounded Base SHA:** `e03fdd02` (`factory/20261207-123040/integration`, including Wave 35 `W35.2` commit `fda4ce1a`)  
**Status:** Core Deterministic 5-Stage Waterfall Implemented & Tested (`AC-WF-1`, `AC-WF-3`, `AC-WF-5`, `AC-WF-6`); **`R2` Stacking / Exclusivity / Commercial-Impact Tie-Break (Owner Decision 2) and `R3` `maxTotalDiscountPct` / Approver (Owner Decision 3) remain explicitly `NEEDS_OWNER (drg only)`** (blocking `AC-WF-2`, `AC-WF-4`, and `AC-WF-7` until owner sign-off).  
**Related:** [NFR-pricing-shared.md](./NFR-pricing-shared.md), [REQ-pricing-contracted-policy.md](./REQ-pricing-contracted-policy.md), [REQ-pricing-margin-guidance.md](./REQ-pricing-margin-guidance.md), [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md).

> **Honest Disclosures (`e03fdd02`):**
> - **Notion MCP:** Live Notion MCP sync returned `401 unauthorized` during Sprint 2; this repository file is the authoritative versioned requirement specification until Notion credentials are restored by the owner (`drg`).
> - **GitNexus:** `.gitnexus/` is absent in this isolated worker checkout (`GITNEXUS_ABSENT`); every `path:line` citation below was verified directly against `git show e03fdd02:<path>`.
> - **Standing Holds Preserved:** Authorizes zero runtime flag changes (`opencrm.pricing.ramp.enabled=false`, `opencrm.jev.*.enabled=false`, `approvals.legacy-local-read-enabled=true`).

---

## 1. Purpose & Scope

The pricing waterfall (`WaterfallExecutor` + `PricingStages`) transforms a line's list unit price into a net unit price and complete step-by-step audit trail (`PriceElement` list) through an ordered sequence of pure `BigDecimal` stages.

This specification pins:
1. The **as-built 5-stage waterfall contract** (`LIST_PRICE` -> `CONTRACTED_PRICE` -> `TIER_VOLUME` -> `ADJUSTMENTS` -> `MARGIN_GUIDANCE`), scale-6 intermediate compounding, deterministic tie-breaking, negative-price rejection, and zero-price safety.
2. The **explicitly unresolved commercial stacking policies (`R2` and `R3`)** that MUST NOT be guessed or coded until **`drg`** resolves Owner Decisions 2 and 3.

---

## 2. As-Built Architecture & Code Grounding (`e03fdd02`)

| Component | Responsibility | Grounded Anchor (`e03fdd02`) |
|---|---|---|
| `ProcedureStageType` | Closed 5-stage enum: `LIST_PRICE`, `CONTRACTED_PRICE`, `TIER_VOLUME`, `ADJUSTMENTS`, `MARGIN_GUIDANCE` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/ProcedureStageType.java:4-9` |
| `WaterfallExecutor` | Executes procedure stages in configured order, carrying immutable `PricingStage.State(unitPrice, margin)` and accumulating `PriceElement` entries | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/WaterfallExecutor.java:16-30` |
| `PricingStages` | Implements all 5 stage transforms at `SCALE = 6` (`RoundingMode.HALF_UP`), `MARGIN_SCALE = 4`; sorts adjustments by `priority` descending then `ruleId` ascending; rejects running unit price `< 0` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:22-38`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:40-100`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:127-129` |
| `WaterfallExecutorTest` | Unit tests verifying stage compounding (`AC-WF-1`), equal-priority lexical `ruleId` tie-break (`AC-WF-3`), zero-price safety & scale-6 rounding (`AC-WF-5`, `AC-WF-6`) | `backend/services/pricing-service/src/test/java/com/opencrm/pricing/procedure/WaterfallExecutorTest.java:56-101`, `backend/services/pricing-service/src/test/java/com/opencrm/pricing/procedure/WaterfallExecutorTest.java:233-293` |

---

## 3. Acceptance Criteria (`AC-WF-1..7`)

### `AC-WF-1` — Ordered Stage Execution & Multiplicative Compounding Math (Landed)
- **Requirement:** Stages MUST execute in declared `ProcedureDefinition` order (`LIST_PRICE` -> `CONTRACTED_PRICE` -> `TIER_VOLUME` -> `ADJUSTMENTS` -> `MARGIN_GUIDANCE`), applying each percentage discount/surcharge to the current running unit price (compounding) and recording an ordered `PriceElement` per step.
- **Worked Reference (`W35.2`):** `listUnitPrice = 100.00`, volume tier `8%` -> `92.00`, adjustment #1 `-10%` -> `82.80`, adjustment #2 `-5%` -> `78.66`; extended across quantity `120` = `9439.20 USD`.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:30-100`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/procedure/WaterfallExecutorTest.java:233-260`.

### `AC-WF-2` — Adjustment Stacking Mode & Mutual-Exclusivity Rules (`NEEDS_OWNER (drg only)` — `R2`)
- **Requirement (Target — Blocked on Owner Decision 2):** Define whether adjustments support explicit stacking modes (`COMPOUND`, `ADDITIVE_ON_STAGE_BASE`, `EXCLUSIVE_BEST_FOR_CUSTOMER`, `EXCLUSIVE_FIRST_MATCH`) and mutual-exclusivity groups across rules.
- **Current As-Built State (`e03fdd02`):** `PricingStages.adjustments` applies every supplied adjustment sequentially on the running unit price (`COMPOUND` only); no exclusivity group or additive-on-base mode exists (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:72-99`).
- **Status:** **`NEEDS_OWNER (drg only)`** — Owner Decision 2.

### `AC-WF-3` — Deterministic Priority & Tie-Breaking Order (Landed Baseline; Commercial-Impact Tie-Break `NEEDS_OWNER`)
- **Requirement:**
  1. **Landed Baseline:** Adjustments MUST sort deterministically by `priority` descending and then `ruleId` ascending (lexicographic) so identical inputs always yield byte-identical prices regardless of input collection ordering.
  2. **Open Policy Extension (`R2`):** Whether equal-priority rules should instead tie-break by commercial impact (largest discount first / smallest price) is gated on Owner Decision 2.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:74-76`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/procedure/WaterfallExecutorTest.java:262-277`.

### `AC-WF-4` — Cumulative Discount Ceiling (`maxTotalDiscountPct`) & Approver Routing (`NEEDS_OWNER (drg only)` — `R3`)
- **Requirement (Target — Blocked on Owner Decision 3):** Define whether a cumulative waterfall discount cap (`maxTotalDiscountPct` measured against list or contracted base) clamps further discounts, fails closed, or routes to a designated approver tier.
- **Current As-Built State (`e03fdd02`):** `PricingStages.adjustments` enforces only a non-negative unit price invariant (`running.signum() < 0` throws `IllegalArgumentException` at `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:87-90`). Quote-level discount policies live in `approval-routing` (`QuotePolicyEvaluator`) without a hardcoded org ceiling (`docs/plans/drg-1025-pricing-approver-threshold-matrix.md:32`).
- **Status:** **`NEEDS_OWNER (drg only)`** — Owner Decision 3.

### `AC-WF-5` — Zero-Price Guardrail & Non-Negative Unit Price Floor (Landed)
- **Requirement:**
  1. Any adjustment that would drive the running unit price strictly below zero MUST fail closed (`IllegalArgumentException`) rather than emitting a negative unit price.
  2. A zero running unit price (`0.000000`) MUST pass cleanly through `MARGIN_GUIDANCE` without divide-by-zero (`state.margin()` stays `null`).
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:87-90`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:104-106`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/procedure/WaterfallExecutorTest.java:279-293`.

### `AC-WF-6` — Intermediate Scale-6 Precision & Final Minor-Unit Rounding (Landed)
- **Requirement:** Intermediate stage unit prices MUST be carried at `SCALE = 6` (`RoundingMode.HALF_UP`) so repeating fractions do not prematurely truncate before multiplying by quantity; final currency minor-unit rounding is applied at the line-total boundary via ISO 4217 `CurrencyRounding` ([NFR-pricing-shared.md](./NFR-pricing-shared.md)).
- **Worked Reference (`W35.2`):** `unitPrice = 33.333333`, `quantity = 3` -> `99.999999` -> `100.00 USD` (`HALF_UP`).
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:19-24`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:127-129`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/procedure/WaterfallExecutorTest.java:279-293`.

### `AC-WF-7` — Cross-Stage Interaction with Contracted Price (`CP-1`) & Stack Cap (`R2`/`R3`) (`NEEDS_OWNER (drg only)`)
- **Requirement (Target — Blocked on Owner Decisions 1, 2, 3):** Once `CP-1` (`FINAL | BASE` in [REQ-pricing-contracted-policy.md](./REQ-pricing-contracted-policy.md)), `R2` (stacking/exclusivity), and `R3` (`maxTotalDiscountPct`) are signed off by `drg`, `WaterfallExecutor` MUST record in `PriceElement` metadata any suppressed stages, excluded rules, or applied ceiling clamps so `CalculationTrace` replay remains 100% deterministic.
- **Status:** **`NEEDS_OWNER (drg only)`** — blocked on Decisions 1, 2, and 3.

---

## 4. Explicit Unresolved Owner Decisions — `NEEDS_OWNER (drg only)`

Per `DEC-032` (strict non-invention rule), the following **2 owner decisions** remain explicitly open and MUST be decided exclusively by **`drg`**:

### Owner Decision 2 — `R2`: Adjustment Stacking Mode, Mutual Exclusivity & Commercial-Impact Tie-Break (`NEEDS_OWNER (drg only)`)
- **Question:**
  1. Should `ADJUSTMENTS` remain strictly multiplicative compounding on the running unit price, or must rules declare a stacking mode (`COMPOUND`, `ADDITIVE_ON_BASE`, `EXCLUSIVE`) and exclusivity group?
  2. When two rules share identical `priority`, should the engine keep deterministic lexical `ruleId` ordering (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:75`) or adopt a commercial-impact tie-breaker (e.g., greatest customer benefit vs. greatest net revenue)?
- **Current As-Built State (`e03fdd02`):** Sequential compounding ordered by `priority DESC, ruleId ASC` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:72-99`).
- **Disposition:** **`NEEDS_OWNER (drg only)`** — zero stacking modes or exclusivity rules invented.

### Owner Decision 3 — `R3`: Cumulative `maxTotalDiscountPct` Ceiling & Approver Policy (`NEEDS_OWNER (drg only)`)
- **Question:**
  1. Should the waterfall enforce a hard `maxTotalDiscountPct` clamp/rejection in `pricing-service`, or leave discount-ceiling enforcement purely to `approval-routing` `CommercialPolicy` (`DISCOUNT_PERCENT`)?
  2. If enforced, what is the ceiling denominator (list price vs. contracted base), what percentage threshold applies, and which approver tier (`DEAL_DESK`, `SALES_VP`, `CFO`) owns exceptions (cross-referenced with [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md) `§3` Decision 2)?
- **Current As-Built State (`e03fdd02`):** Only non-negative unit price (`>= 0`) is enforced inside `PricingStages.adjustments`; no hardcoded `maxTotalDiscountPct` exists.
- **Disposition:** **`NEEDS_OWNER (drg only)`** — zero percentage caps or approver roles invented.
