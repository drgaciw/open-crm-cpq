# Requirement Specification: Multi-Currency & FX Rate Management (`[Pricing F3]`)

**ID:** REQ-PRC-F3  
**Story:** `DRG-1028` (`[Pricing F3]` Multi-Currency Pricing, Effective-Dated FX Rates & ISO 4217 Rounding)  
**Grounded Base SHA:** `e03fdd02` (`factory/20261207-123040/integration`, including Wave 35 `W35.2` commit `fda4ce1a`)  
**Status:** ISO 4217 Rounding Matrix (`CurrencyRounding`), Effective-Dated Manual Scale-8 FX Rate Storage (`CurrencyRateService`), and Currency-Mismatch Fail-Closed Guard (`PriceLinesCurrencyCheck`) Implemented & Tested (`AC-FX-1..3`); **`FX-1` (Model A vs Model B conversion timing/architecture), stale-rate age threshold, and single FX source of truth (Owner Decision 4) remain explicitly `NEEDS_OWNER (drg only)`** (blocking `AC-FX-4..6` until owner sign-off).  
**Related:** [NFR-pricing-shared.md](./NFR-pricing-shared.md), [REQ-pricing-contracted-policy.md](./REQ-pricing-contracted-policy.md), [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md), [ADR-006](../adr/ADR-006-entities-never-at-api-boundary.md), [ADR-016](../adr/ADR-016-identity-authentication-service-trust.md).

> **Honest Disclosures (`e03fdd02`):**
> - **Notion MCP:** Live Notion MCP sync returned `401 unauthorized` during Sprint 2; this repository file is the authoritative versioned requirement specification until Notion credentials are restored by the owner (`drg`).
> - **GitNexus:** `.gitnexus/` is absent in this isolated worker checkout (`GITNEXUS_ABSENT`); every `path:line` citation below was verified directly against `git show e03fdd02:<path>`.
> - **Standing Holds Preserved:** Authorizes zero runtime flag changes (`opencrm.pricing.ramp.enabled=false`, `opencrm.jev.*.enabled=false`, `approvals.legacy-local-read-enabled=true`).

---

## 1. Purpose & Scope

Multi-currency pricing ensures every monetary calculation respects ISO 4217 minor-unit precision, prevents silent currency mixing, and governs how effective-dated foreign-exchange (`FX`) rates are recorded, validated, and applied across CPQ pricing flows.

This specification pins:
1. The **as-built multi-currency safety & FX storage contract** (`AC-FX-1..3`): ISO 4217 rounding (`0`/`2`/`3` minor units, `HALF_UP` default), scale-8 effective-dated `CurrencyRate` persistence with `409` overlap rejection and `404` fail-closed lookup miss, and fail-closed currency-mismatch guards.
2. The **explicitly unresolved FX conversion architecture (`FX-1`, stale-rate age limit, and single FX source of truth — Owner Decision 4)** that MUST NOT be invented or hardcoded before **`drg`** signs off.

---

## 2. As-Built Architecture & Code Grounding (`e03fdd02`)

| Component | Responsibility | Grounded Anchor (`e03fdd02`) |
|---|---|---|
| `CurrencyRate` | Persistent entity storing `(fromCurrency, toCurrency, rate @ RATE_SCALE = 8, effectiveFrom, effectiveTo)` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRate.java:16-44` |
| `CurrencyRateService` | Validates `<= 8` decimal places (`CURRENCY_RATE_SCALE`), rejects overlapping effective windows with **`HTTP 409 CONFLICT` (`CURRENCY_RATE_OVERLAP`)**, resolves `asOf` rate or fails closed with `404` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRateService.java:23-84` |
| `CurrencyRounding` | Injectable ISO 4217 minor-unit rounder (`Currency.getDefaultFractionDigits()`, default `RoundingMode.HALF_UP`); fails closed on blank, unknown, or minor-unit-less (`XAU`) currency codes | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRounding.java:10-64` |
| `PriceLinesCurrencyCheck` | Fails closed (`422`) when a line's resolved list price currency does not match the quote/request currency (zero silent conversion) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/lines/PriceLinesCurrencyCheck.java:16-45` |
| `PricingRoleSecurityConfiguration` | Restricts FX rate recording writes strictly to `Admin` role | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/config/PricingRoleSecurityConfiguration.java:66-69` |
| `CurrencyRateServiceTest` & `CurrencyRoundingTest` | Unit tests verifying scale-8 `USD->JPY` conversion (`151.25000000`, `19.99 -> JPY 3023`), `409` overlap, `KWD` 3-decimal & `JPY` 0-decimal `HALF_UP` | `backend/services/pricing-service/src/test/java/com/opencrm/pricing/currency/CurrencyRateServiceTest.java:46-57`, `backend/services/pricing-service/src/test/java/com/opencrm/pricing/currency/CurrencyRateServiceTest.java:83-135`, `backend/services/pricing-service/src/test/java/com/opencrm/pricing/currency/CurrencyRoundingTest.java:15-28`, `backend/services/pricing-service/src/test/java/com/opencrm/pricing/currency/CurrencyRoundingTest.java:75-83` |

---

## 3. Acceptance Criteria (`AC-FX-1..6`)

### `AC-FX-1` — Scale-8 Effective-Dated FX Rate Precision & ISO 4217 Conversion Rounding (Landed)
- **Requirement:**
  1. `CurrencyRate` MUST store exchange rates at `RATE_SCALE = 8` (`precision = 19, scale = 8`), rejecting rates with `> 8` fractional digits (`CURRENCY_RATE_SCALE`) rather than silently truncating.
  2. Monetary amounts converted with a scale-8 rate MUST round to the target currency's ISO 4217 minor units via `CurrencyRounding` (`HALF_UP` default).
- **Worked Reference (`W35.2`):** `USD -> JPY` rate `151.25000000` applied to `19.99 USD` rounds to `3023 JPY` (`0` minor units); `KWD 12.3456` rounds to `12.346` (`3` minor units).
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRate.java:29-38`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRateService.java:41-46`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/currency/CurrencyRateServiceTest.java:46-57`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/currency/CurrencyRoundingTest.java:15-28`.

### `AC-FX-2` — ISO 4217 Minor-Unit Matrix & Fail-Closed Currency Validation (Landed)
- **Requirement:** `CurrencyRounding` MUST derive scale from `java.util.Currency.getDefaultFractionDigits()` (`0` for `JPY`, `2` for `USD`/`EUR`/`GBP`, `3` for `KWD`/`BHD`/`OMR`), default to `RoundingMode.HALF_UP` (`JPY 0.5 -> 1`), and fail closed (`IllegalArgumentException` / `422`) on null, blank, unknown, or minor-unit-less (`XAU`) codes.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRounding.java:38-59`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/currency/CurrencyRoundingTest.java:75-83`.

### `AC-FX-3` — Non-Overlapping Effective Windows (`HTTP 409`) & Fail-Closed Lookup Miss (`HTTP 404`) (Landed)
- **Requirement:**
  1. Recording an overlapping effective-dated `(fromCurrency, toCurrency)` window MUST fail closed with **`HTTP 409 CONFLICT`** (`CURRENCY_RATE_OVERLAP`).
  2. Querying `getRate(from, to, asOf)` when no effective rate covers `asOf` MUST fail closed (`404 ResourceNotFoundException`); pricing MUST NEVER fabricate a `1.0` rate or fall back to an expired rate.
  3. Line pricing MUST fail closed (`422`) on list-price vs. quote currency mismatch (`PriceLinesCurrencyCheck`) until an explicit FX conversion model (`FX-1`) is adopted.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRateService.java:57-76`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/lines/PriceLinesCurrencyCheck.java:16-45`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/currency/CurrencyRateServiceTest.java:83-135`.

### `AC-FX-4` — Multi-Currency Conversion Architecture (`FX-1`: Model A vs Model B) (`NEEDS_OWNER (drg only)`)
- **Requirement (Target — Blocked on Owner Decision 4):** Define whether multi-currency quoting uses:
  - **Model A (Native Multi-Currency Price Books):** Each supported quote currency carries native list & contracted prices; FX rates are used solely for reporting/rollup/analytics (no runtime line conversion during waterfall execution), OR
  - **Model B (Base-Currency Price Book + Runtime FX Conversion):** Quotes convert base-currency list prices into quote currency via `CurrencyRateService` at a defined waterfall boundary (pre-waterfall vs. post-waterfall), pinning the exact `rateId`, `rate`, and `effectiveFrom` in `CalculationTrace` for deterministic replay (`NFR-PRC-1`).
- **Status:** **`NEEDS_OWNER (drg only)`** — Owner Decision 4 (`FX-1`).

### `AC-FX-5` — Stale-Rate Age Limit & Override Governance (`NEEDS_OWNER (drg only)`)
- **Requirement (Target — Blocked on Owner Decision 4):** Define the maximum allowed age (`___ days`) of an effective FX rate before pricing either warns or fails closed (`STALE_FX_RATE`), and specify whether a quote-level FX override is permitted and which approver tier owns it (cross-referenced in [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md) `§2` row 10).
- **Current As-Built State (`e03fdd02`):** No staleness TTL check or FX override approval route exists in `pricing-service` or `approval-routing`.
- **Status:** **`NEEDS_OWNER (drg only)`** — Owner Decision 4.

### `AC-FX-6` — Single Authoritative FX Source of Truth Across Services (`NEEDS_OWNER (drg only)`)
- **Requirement (Target — Blocked on Owner Decision 4):** Designate the single authoritative system of record for FX rates (`pricing-service` `currency_rates` manual `Admin` ledger vs. external treasury/ERP feed synced into `currency_rates`) and define triangulation/inverse-rate rules (direct pair only vs. USD pivot triangulation) so `pricing-service`, `quote-service`, and `contract-asset-management` never diverge.
- **Status:** **`NEEDS_OWNER (drg only)`** — Owner Decision 4.

---

## 4. Explicit Unresolved Owner Decision — `NEEDS_OWNER (drg only)`

Per `DEC-032` (strict non-invention rule), the following owner decision remains explicitly open and MUST be decided exclusively by **`drg`**:

### Owner Decision 4 — `FX-1` Conversion Model, Stale-Rate Threshold & Single FX Source of Truth (`NEEDS_OWNER (drg only)`)
- **Questions:**
  1. **Conversion Model (`FX-1`):** Adopt **Model A** (native per-currency price books only; FX for reporting) or **Model B** (runtime conversion from base price book via `CurrencyRateService`, specifying pre- vs. post-waterfall conversion and triangulation rules)?
  2. **Stale-Rate Threshold:** After how many days (`___ days`) is an open-ended manual FX rate considered stale, and should staleness warn, block, or route to an approver?
  3. **Single FX Source of Truth:** Is `pricing-service` `currency_rates` (currently `Admin`-entered manual rates at `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRateService.java:30-65`) the authoritative ledger, or will an upstream ERP/treasury feed synchronize rates?
- **Current As-Built State (`e03fdd02`):** Manual effective-dated scale-8 rates (`CurrencyRateService`), ISO 4217 rounding (`CurrencyRounding`), and strict no-silent-conversion (`PriceLinesCurrencyCheck`) are landed; `FX-1`, staleness days, and feed ownership are intentionally unimplemented.
- **Disposition:** **`NEEDS_OWNER (drg only)`** — zero conversion architecture, TTL days, or feed contracts invented.
