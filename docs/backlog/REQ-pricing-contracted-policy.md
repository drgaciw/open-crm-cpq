# Requirement Specification: Contracted Price Policy & Precedence (`[Pricing F2]`)

**ID:** REQ-PRC-F2  
**Story:** `DRG-1027` (`[Pricing F2]` Account-Specific Contracted Pricing — Validity Windows, Currency Isolation, Immutability & `CP-1` Precedence)  
**Grounded Base SHA:** `e03fdd02` (`factory/20261207-123040/integration`, including Wave 35 `W35.2` commit `fda4ce1a`)  
**Status:** Persistence, Inclusive Validity Bounds, Overlap Rejection, Currency Isolation & Scale-6 Immutability Implemented & Tested (`AC-CP-3..6`); **`CP-1` (`FINAL | BASE` precedence semantics, Owner Decision 1) remains explicitly `NEEDS_OWNER (drg only)`** (blocking `AC-CP-1` and `AC-CP-2` adoption until owner sign-off).  
**Related:** [NFR-pricing-shared.md](./NFR-pricing-shared.md), [REQ-pricing-waterfall-stacking.md](./REQ-pricing-waterfall-stacking.md), [REQ-pricing-multicurrency-fx.md](./REQ-pricing-multicurrency-fx.md), [ADR-006](../adr/ADR-006-entities-never-at-api-boundary.md).

> **Honest Disclosures (`e03fdd02`):**
> - **Notion MCP:** Live Notion MCP sync returned `401 unauthorized` during Sprint 2; this repository file is the authoritative versioned requirement specification until Notion credentials are restored by the owner (`drg`).
> - **GitNexus:** `.gitnexus/` is absent in this isolated worker checkout (`GITNEXUS_ABSENT`); every `path:line` citation below was verified directly against `git show e03fdd02:<path>`.
> - **Standing Holds Preserved:** Authorizes zero runtime flag changes (`opencrm.pricing.ramp.enabled=false`, `opencrm.jev.*.enabled=false`, `approvals.legacy-local-read-enabled=true`).

---

## 1. Purpose & Scope

Account-specific contracted prices override list prices for a specific `(customerExternalId, productExternalId, currency)` tuple over an inclusive validity window `[validFrom, validTo]` (open-ended when `validTo == null`).

This specification pins:
1. The **as-built contracted-price persistence and resolution invariants** (`AC-CP-3..6`): inclusive date bounds, fail-closed `409` overlap rejection, currency isolation, scale-6 precision, and append-only immutability.
2. The **open commercial precedence policy (`CP-1` — Owner Decision 1)** governing whether a matched contracted price is **`FINAL`** (skips downstream volume tiers and promotional adjustments) or **`BASE`** (acts as the starting price for downstream waterfall stages).

---

## 2. As-Built Architecture & Code Grounding (`e03fdd02`)

| Component | Responsibility | Grounded Anchor (`e03fdd02`) |
|---|---|---|
| `ContractedPrice` | Immutable append-only JPA entity (`updatable = false` columns) storing `(customerExternalId, productExternalId, currencyCode, unitPrice @ scale 6, validFrom, validTo)` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/contracted/ContractedPrice.java:18-52` |
| `ContractedPriceService` | Validates `validTo >= validFrom`, enforces non-overlapping windows per `(customer, product, currency)` via pre-save check (`CONTRACTED_PRICE_OVERLAP`) + DB constraint `contracted_prices_no_overlap` (`CONTRACTED_PRICE_CONFLICT`, `HTTP 409`), resolves effective price via `findEffective` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/contracted/ContractedPriceService.java:28-51`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/contracted/ContractedPriceService.java:63-81`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/contracted/ContractedPriceService.java:94-140` |
| `PricingStages.contractedPrice` | Replaces running unit price when `inputs.contractedUnitPrice() != null` and passes result forward into subsequent stages (`TIER_VOLUME`, `ADJUSTMENTS`, `MARGIN_GUIDANCE`) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:46-55` |
| `ContractedPriceServiceTest` | Unit tests verifying inclusive validity bounds (`AC-CP-3`), overlap `409` & currency isolation (`AC-CP-4`, `AC-CP-5`), scale-6 & append-only immutability (`AC-CP-6`) | `backend/services/pricing-service/src/test/java/com/opencrm/pricing/contracted/ContractedPriceServiceTest.java:74-100`, `backend/services/pricing-service/src/test/java/com/opencrm/pricing/contracted/ContractedPriceServiceTest.java:176-261` |

---

## 3. Acceptance Criteria (`AC-CP-1..6`)

### `AC-CP-1` — Contracted Price Precedence Mode (`CP-1`: `FINAL` vs `BASE`) (`NEEDS_OWNER (drg only)`)
- **Requirement (Target — Blocked on Owner Decision 1):** Specify whether a matched contracted price:
  - **Option A (`BASE`):** Replaces the list price and continues through `TIER_VOLUME` and `ADJUSTMENTS` (matching current `PricingStages.contractedPrice` behavior at `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:47-55`), OR
  - **Option B (`FINAL`):** Short-circuits downstream `TIER_VOLUME` and `ADJUSTMENTS` so contracted rates cannot be stacked with general discounts (proceeding straight to `MARGIN_GUIDANCE`), OR
  - **Option C (Per-Record Policy Flag):** Each `ContractedPrice` explicitly declares `precedenceMode = FINAL | BASE`.
- **Status:** **`NEEDS_OWNER (drg only)`** — Owner Decision 1 (`CP-1`).

### `AC-CP-2` — Downstream Stage Suppression & Audit Visibility Under `CP-1` (`NEEDS_OWNER (drg only)`)
- **Requirement (Target — Blocked on Owner Decision 1):** Once `CP-1` is decided by `drg`, `CalculationTrace` / `PriceElement` output MUST unambiguously distinguish contracted-price replacement from list-price fallback and record whether downstream discount stages were applied or suppressed by `CP-1`.
- **Status:** **`NEEDS_OWNER (drg only)`** — blocked on Owner Decision 1 (`CP-1`).

### `AC-CP-3` — Inclusive `[validFrom, validTo]` Date-Window Resolution (Landed)
- **Requirement:** `ContractedPriceService.find(...)` / `get(...)` MUST treat both `validFrom` and `validTo` as inclusive dates (`validFrom <= asOf <= validTo`, or `validFrom <= asOf` when `validTo == null`). One day past `validTo` MUST miss (no stale contracted price bleed).
- **Worked Reference (`W35.2`):** Contracted price valid through `2026-12-31` matches on `asOf = 2026-12-31` and returns empty on `asOf = 2027-01-01`.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/contracted/ContractedPriceService.java:105-115`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/contracted/ContractedPriceServiceTest.java:193-207`.

### `AC-CP-4` — Fail-Closed `HTTP 409` Overlap Rejection Within Scope (Landed)
- **Requirement:** Recording a second `ContractedPrice` whose inclusive window `[validFrom, validTo]` intersects an existing row for the same `(customerExternalId, productExternalId, currency)` MUST fail closed with **`HTTP 409 CONFLICT`** (`CONTRACTED_PRICE_OVERLAP` in service check or `CONTRACTED_PRICE_CONFLICT` from PostgreSQL exclusion constraint `contracted_prices_no_overlap`). Inverted ranges (`validTo < validFrom`) MUST fail closed with `INVALID_CONTRACTED_PRICE`.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/contracted/ContractedPriceService.java:30-46`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/contracted/ContractedPriceService.java:78-81`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/contracted/ContractedPriceService.java:121-140`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/contracted/ContractedPriceServiceTest.java:209-232`.

### `AC-CP-5` — Strict Currency Isolation (Zero Implicit FX Conversion) (Landed)
- **Requirement:** Contracted prices MUST be partitioned by ISO 4217 `currencyCode`. A contracted price recorded in `USD` MUST NEVER match or silently convert for a `EUR` lookup (and overlapping dates across different currencies for the same customer + product MUST be allowed independently).
- **Worked Reference (`W35.2`):** `EUR` contracted price recorded on identical dates does not collide with `USD` and is isolated on `find(...)`.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/contracted/ContractedPriceService.java:105-115`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/contracted/ContractedPriceServiceTest.java:209-232`.

### `AC-CP-6` — Scale-6 Unit Precision & Append-Only Immutability (Landed)
- **Requirement:** Persisted `unitPrice` MUST be stored at `PRICE_SCALE = 6` (`BigDecimal`) and `ContractedPrice` records MUST be append-only immutable (`@Column(..., updatable = false)`) so historical quote replays (`NFR-PRC-1`, `NFR-PRC-4`) never drift due to in-place updates.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/contracted/ContractedPrice.java:27-52`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/contracted/ContractedPriceService.java:34`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/contracted/ContractedPriceServiceTest.java:234-261`.

---

## 4. Explicit Unresolved Owner Decision — `NEEDS_OWNER (drg only)`

Per `DEC-032` (strict non-invention rule), the following owner decision remains explicitly open and MUST be decided exclusively by **`drg`**:

### Owner Decision 1 — `CP-1`: Contracted Price `FINAL` vs `BASE` Precedence Semantics (`NEEDS_OWNER (drg only)`)
- **Question:** When an account has an active `ContractedPrice` on the pricing `asOf` date, should that rate act as:
  1. **`BASE`** (replaces `LIST_PRICE`, then `TIER_VOLUME` and `ADJUSTMENTS` still apply on top — current as-built behavior in `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:47-55`),
  2. **`FINAL`** (short-circuits `TIER_VOLUME` and `ADJUSTMENTS` so contracted rates are net-final, continuing only to observe-only `MARGIN_GUIDANCE`), or
  3. **Per-contract explicit mode (`FINAL | BASE`)** persisted on `ContractedPrice`?
- **Current As-Built State (`e03fdd02`):** `PricingStages.contractedPrice` replaces `state.unitPrice()` and continues to subsequent stages (`BASE` behavior); no `precedenceMode` column or short-circuit flag exists.
- **Disposition:** **`NEEDS_OWNER (drg only)`** — zero policy mode invented or altered.
