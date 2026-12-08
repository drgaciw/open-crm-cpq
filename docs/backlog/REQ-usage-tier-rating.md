# Requirements: Usage-tier rating for quoting (`BC-03-12`)

**ID:** REQ-PRC-002  
**Status:** Accepted — Owner sign-off by `drg` at `2026-12-07 23:00 UTC` (`18:00 EST`) per `DEC-013` (closes `DRG-337` prerequisite `OQ-337-1`).  
**Created:** 2026-12-07  
**Story:** [DRG-337](https://linear.app/drgamtd-workspace/issue/DRG-337/bc-03-12-usage-tier-rating-for-quoting) (`[BC-03-12]` Usage-tier rating for quoting)  
**Parent Epic:** [DRG-283](https://linear.app/drgamtd-workspace/issue/DRG-283) (`BC-03` Pricing)  
**Related:** [ADR-023](../adr/ADR-023-price-ramp-schedule-model.md) (D-07/D-09), [REQ-price-ramping.md](./REQ-price-ramping.md), [DRG-337 Decision Brief](../renewals-amendments/prereq/story-drg-337-usage-tier-decision-brief.md), [DRG-471 Decision Brief](../plans/drg-471-rate-usage-per-period-decision-brief.md), [DRG-435](https://linear.app/drgamtd-workspace/issue/DRG-435) (`BC-03-05`), [DRG-340](https://linear.app/drgamtd-workspace/issue/DRG-340) (`BC-09-06`), [ADR-006](../adr/ADR-006-entities-never-at-api-boundary.md), [ADR-008](../adr/ADR-008-postgres-schema-per-service.md), [ADR-016](../adr/ADR-016-identity-authentication-service-trust.md).

> **Owner Sign-Off (`2026-12-07 23:00 UTC` / `18:00 EST`, Project Owner `drg`):**
>
> > "i am the owner, i sign off on:
> > • DRG-337 / DRG-470 / DRG-471 / DRG-557 / DRG-569 (usage ingestion/rating/true-up — Proposed briefs awaiting owner words)
> > • DRG-687 (ADR-041 opportunity-service extraction — Proposed ADR awaiting acceptance)
> > • DRG-582 / DRG-625 (S4 rollout & DEF-582-1 — held behind OQ-582-* and AssetLifecycleReadiness)
> > proceed with the parallel implementation of these"

---

## 1. Outcome & Scope Boundaries

### 1.1 In Scope (`BC-03-12` / `DRG-337`)

`pricing-service` owns quoting-time **usage-tier rate schedules** (`RateTierSchedule` + ordered `RateTier` brackets) and a pure, deterministic **usage-tier evaluator** (`RateTierEvaluator`) that rates an estimated usage quantity into `PriceElement`s, a per-tier breakdown, and a replayable SHA-256 `traceDigest`:

- Persistence in `pricing` schema via additive Flyway migration `V20__create_rate_tier_schedules.sql` (+ manual rollback `db/rollback/V20__drop_rate_tier_schedules.sql`). Existing migrations `V1`–`V19` remain immutable.
- Three deterministic rating models: `GRADUATED`, `VOLUME`, and `STAIRSTEP`.
- Fail-closed, tenant-scoped, DTO-only REST API at `/api/v1/pricing/rate-tiers` (`ADR-006`, `ADR-016`).
- Immutable schedule identifier and version (`rateScheduleUuid`, `rateScheduleVersion`) forming the quoting-to-`BC-09-03` (`DRG-471`) handoff boundary.

### 1.2 Explicit Non-Overlap Boundaries

| Adjacent Capability | Boundary Rule (Mandatory) |
|---|---|
| **ADR-023 D-07 / D-09 Price Ramping (`DRG-336`)** | Strictly separate. `opencrm.pricing.ramp.enabled` stays `false` and `opencrm.pricing.metrics.acv-version` stays `legacy`. Zero edits to `RampPeriodPricer`, ramp orchestration, or `execute/01..04` golden fixtures. Ramp period-quantity tiers (D-07) apply to recurring seat counts per ramp period, **not** consumption-based usage rating. |
| **`BC-03-05` Adjustment / Volume Tiers (`DRG-435`)** | Strictly separate. `BC-03-05` (`DefineAdjustmentRule`, `ProcedureStageType.TIER_VOLUME`, `PricingStages.tierVolume`) applies whole-line percentage/amount discounts inside a pricing waterfall. `BC-03-12` rates estimated usage volume against unit-rate/flat-fee consumption brackets into `PriceElement`s. Shared low-level primitives (such as `PriceElement`) may be reused; neither story replaces the other. |
| **Prepaid Credit Draw-Down (`DRG-340` / `BC-09-06`)** | Strictly separate ADR-023 D-09 sibling. No prepaid balance ledger, draw-down rules, or credit tables are authored under `DRG-337`. |
| **Scalar Overage Rule (`usage-overage-charge.drl` / `rule-002`)** | Non-acceptance adjacent corpus on `QuoteFact`. Must not be modified, deleted, or cited as `BC-03-12` completion. |
| **`ProductType.SAAS_USAGE_METERED`** | Catalog classification enum only; presence of the enum is not `BC-03-12` acceptance, and `DRG-337` does not alter existing ramp/subscription product-type exclusions. |
| **Runtime Metering & Period Rating (`DRG-470`, `DRG-471`, `DRG-557`, `DRG-569`)** | Owned by `contract-asset-management`. `DRG-337` does **not** persist meter readings, run period close `RateUsage`, emit `UsageIngested`/`UsageRated`, or implement capacity true-up policies. |

---

## 2. Data Model & Validation Invariants (`pricing` Schema, `V20`)

### 2.1 Tables (`V20__create_rate_tier_schedules.sql`)

- **`pricing.rate_tier_schedules`:**
  - `id` (PK), `uuid` (unique external identifier), `tenant_id` (UUID, non-null), `product_external_id` (non-null), `metric_code` (non-null), `currency_code` (ISO 4217 3-char, non-null), `tier_model` (`CHECK (tier_model IN ('GRADUATED', 'VOLUME', 'STAIRSTEP'))`), `valid_from` (date, non-null), `valid_to` (date, nullable for open-ended validity), `schedule_version` (integer `>= 1`, non-null), audit columns (`created_at`, `created_by`, `updated_at`).
  - Non-overlap invariant: PostgreSQL `btree_gist` exclusion constraint guaranteeing that no two active schedules for the same `(tenant_id, product_external_id, metric_code, currency_code)` have overlapping `[valid_from, valid_to]` date ranges (matching `V17__contracted_prices.sql`).
- **`pricing.rate_tiers`:**
  - `id` (PK), `schedule_id` (FK → `pricing.rate_tier_schedules(id)`), `tier_order` (1-based integer), `lower_bound` (`NUMERIC`, `>= 0`), `upper_bound` (`NUMERIC`, nullable for unbounded top bracket), `unit_rate` (`NUMERIC(19,4)`, `>= 0`), `flat_fee` (`NUMERIC(19,2)`, `>= 0`).
  - Uniqueness: `UNIQUE (schedule_id, tier_order)`.
- **Manual rollback (`db/rollback/V20__drop_rate_tier_schedules.sql`):** drops `pricing.rate_tiers`, `pricing.rate_tier_schedules`, and removes `version = '20'` from `pricing.flyway_schema_history` in one transaction without `CASCADE`.

### 2.2 Validation Invariants & Error Contract

Every write (`POST`) and every evaluation enforces the following invariants:

| Rule | Invariant | HTTP Status & Error Code |
|---|---|---|
| **Non-empty tiers** | A schedule must contain at least one `RateTier`. | `400` `INVALID_RATE_TIER_SCHEDULE` |
| **Zero origin** | First tier (ordered by `tierOrder`) must have `lowerBound == 0`. | `400` `INVALID_RATE_TIER_SCHEDULE` |
| **Strict increasing bounds** | For every bounded tier (`upperBound != null`), `lowerBound < upperBound`. | `400` `INVALID_RATE_TIER_SCHEDULE` |
| **Contiguity (no gaps/overlaps)** | For every adjacent pair `(k, k+1)`, `tier[k].upperBound != null` and `tier[k].upperBound.compareTo(tier[k+1].lowerBound) == 0`. | `400` `INVALID_RATE_TIER_SCHEDULE` |
| **Unbounded top tier** | At most one tier may have `upperBound == null`, and it must be the final tier. | `400` `INVALID_RATE_TIER_SCHEDULE` |
| **Non-negative monetary rates** | `unitRate >= 0` and `flatFee >= 0` on every tier (`null` defaults to `0` where allowed or is rejected per DTO validation). | `400` `INVALID_RATE_TIER_SCHEDULE` |
| **Valid date window** | If `validTo != null`, `validFrom <= validTo`. | `400` `INVALID_RATE_TIER_SCHEDULE` |
| **No overlapping schedule** | Active schedules with identical `(tenantId, productExternalId, metricCode, currencyCode)` cannot overlap in `[validFrom, validTo]`. | `409` `RATE_TIER_SCHEDULE_OVERLAP` |
| **Valid usage quantity** | Evaluation quantity must be non-null and `>= 0` (and within bounded schedule maximum if no unbounded top tier exists). | `400` `INVALID_USAGE_QUANTITY` |

---

## 3. Mathematical Definitions & Worked Examples

Let $Q \ge 0$ be the estimated usage quantity, and let tiers $k = 1 \dots n$ be ordered by `tierOrder` with contiguous brackets:
- Tier $1$ covers $[0, U_1]$ (inclusive at both $0$ and $U_1$, or $[0, \infty)$ when `upperBound == null`).
- Subsequent tiers $k \ge 2$ cover $(L_k, U_k]$ where $L_k = U_{k-1}$ (or $(L_n, \infty)$ for an unbounded top tier where `upperBound == null`).
- Each tier carries `unitRate` $r_k \ge 0$ (scale 4) and `flatFee` $f_k \ge 0$ (scale 2).
- Exact boundary behavior: $Q = 0$ and $Q = U_1$ match Tier $1$; $Q = U_k$ ($k \ge 2$) matches Tier $k$; for a bounded top tier ($U_n \neq \text{null}$), $Q = U_n$ is valid in Tier $n$ while $Q > U_n$ fails with HTTP `400 INVALID_USAGE_QUANTITY`. This interval convention matches both `DRG-337` (`RateTierEvaluator`) and `DRG-471` (`UsagePeriodRateCalculator`).

### 3.1 `GRADUATED` (Marginal Slice Rating)

Each tier rates only the portion of $Q$ falling inside Tier $1$'s $[0, U_1]$ or Tier $k$'s $(L_k, U_k]$ ($k \ge 2$):

- $\text{sliceQty}_k = \begin{cases} 0 & \text{if } Q \le L_k \\ \min(Q, U_k) - L_k & \text{if } Q > L_k \text{ and } U_k \neq \text{null} \\ Q - L_k & \text{if } Q > L_k \text{ and } U_k = \text{null} \end{cases}$
- $\text{tierAmount}_k = \begin{cases} 0.00 & \text{if } \text{sliceQty}_k = 0 \\ \text{round}_2(\text{sliceQty}_k \times r_k + f_k) & \text{if } \text{sliceQty}_k > 0 \end{cases}$
- $\text{totalAmount} = \sum_{k=1}^{n} \text{tierAmount}_k$

**Worked Example (`GRADUATED`):**
Tiers:
1. `[0, 100]`: `unitRate = 1.0000`, `flatFee = 0.00`
2. `(100, 500]`: `unitRate = 0.7500`, `flatFee = 10.00`
3. `(500, ∞)` (`upperBound = null`): `unitRate = 0.5000`, `flatFee = 0.00`

For `Q = 600`:
- Tier 1: `sliceQty = 100`, `100 × 1.0000 + 0.00 = $100.00`
- Tier 2: `sliceQty = 400`, `400 × 0.7500 + 10.00 = $310.00`
- Tier 3: `sliceQty = 100`, `100 × 0.5000 + 0.00 = $50.00`
- **Total:** `$460.00` (for `Q = 0`, all `sliceQty = 0`, Total = `$0.00`; for `Q = 100`, Tier 1 only = `$100.00`).

### 3.2 `VOLUME` (All-Units Bracket Rating)

All $Q$ units are rated at the single bracket $m$ matching $Q$:

- Select the unique tier $m$ where:
  - for $m = 1$: $0 \le Q$ and ($U_1 = \text{null}$ or $Q \le U_1$), i.e., $Q \in [0, U_1]$;
  - for $m \ge 2$: $L_m < Q$ and ($U_m = \text{null}$ or $Q \le U_m$), i.e., $Q \in (L_m, U_m]$ (or $(L_n, \infty)$ when $U_n = \text{null}$).
  *(If the final tier is bounded, $Q = U_n$ is valid in Tier $n$; any $Q > U_n$ is rejected with `400 INVALID_USAGE_QUANTITY`.)*
- $\text{totalAmount} = \text{round}_2(Q \times r_m + f_m)$.

**Worked Example (`VOLUME`):**
Using the same three tiers above for `Q = 600`:
- Matching bracket: Tier 3 `(500, ∞)` (`unitRate = 0.5000`, `flatFee = 0.00`).
- **Total:** `600 × 0.5000 + 0.00 = $300.00`.

For `Q = 250`:
- Matching bracket: Tier 2 `(100, 500]` (`unitRate = 0.7500`, `flatFee = 10.00`).
- **Total:** `250 × 0.7500 + 10.00 = $197.50`.

### 3.3 `STAIRSTEP` (Flat Bracket Fee)

The entire quantity $Q$ maps to a single flat fee for the matching bracket $m$:

- Select the unique tier $m$ using the same bracket rule ($Q \in [0, U_1]$ for $m = 1$, or $Q \in (L_m, U_m]$ / $(L_n, \infty)$ for $m \ge 2$).
- $\text{totalAmount} = \text{round}_2(f_m)$ (`unitRate` does not multiply $Q$).

**Worked Example (`STAIRSTEP`):**
Tiers:
1. `[0, 100]`: `flatFee = 50.00`
2. `(100, 500]`: `flatFee = 200.00`
3. `(500, ∞)` (`upperBound = null`): `flatFee = 450.00`

- For `Q = 250`: matches Tier 2 `(100, 500]` → **Total:** `$200.00`.
- For `Q = 100`: matches Tier 1 `[0, 100]` → **Total:** `$50.00`.
- For `Q = 0`: matches Tier 1 `[0, 100]` → **Total:** `$50.00`.

---

## 4. Precision, Determinism & Trace Output

- **Arithmetic:** Strict `java.math.BigDecimal` with `RoundingMode.HALF_UP` throughout; floating-point (`double`/`float`) is forbidden.
- **Scales:**
  - Unit rates: scale **4** (`HALF_UP`).
  - Per-tier amounts, flat fees, and line/total amounts: scale **2** (`HALF_UP`).
  - Intermediate multiplication `sliceQty × unitRate` preserves exact precision before rounding the tier amount to scale 2; total amount is the exact sum of rounded scale-2 tier amounts.
- **Structured Output:**
  - `List<PriceElement>` (reusing `com.opencrm.pricing.procedure.PriceElement`) representing the rated tier elements for quoting consumption.
  - Per-tier breakdown list (`tierOrder`, `lowerBound`, `upperBound`, `appliedQuantity`, `unitRate`, `flatFee`, `tierAmount`).
  - Total rated amount (`totalAmount`), `currencyCode`, `tierModel`, `scheduleUuid`, `scheduleVersion`.
- **Deterministic Replay (`traceDigest`):**
  - Every evaluation computes a lowercase 64-character hex **SHA-256 `traceDigest`** over canonical serialized schedule metadata (`scheduleUuid`, `scheduleVersion`, `productExternalId`, `metricCode`, `currencyCode`, `tierModel`, ordered tier brackets), evaluation inputs (`quantity`, `asOfDate`), and canonical rounded tier/total outputs.
  - Replaying identical inputs against the same schedule version must yield byte-identical monetary totals, `PriceElement`s, and `traceDigest`.

---

## 5. Fail-Closed API & Security Contract (`ADR-006`, `ADR-016`)

All endpoints under `/api/v1/pricing/rate-tiers` return DTOs wrapped in `ApiResponse<...>` (never JPA entities per `ADR-006`). Security rules live in a dedicated `RateTierSecurityConfiguration` (`OpenCrmSecurityCustomizer` bean) leaving `PricingRoleSecurityConfiguration` untouched.

| Method & Path | Allowed Roles (`ADR-016`) | Behavior & Status Codes |
|---|---|---|
| `POST /api/v1/pricing/rate-tiers` | `Admin` only | Creates a new tenant-scoped `RateTierSchedule` + `RateTier` rows. Returns `201 Created`, `400 INVALID_RATE_TIER_SCHEDULE`, or `409 RATE_TIER_SCHEDULE_OVERLAP`. |
| `GET /api/v1/pricing/rate-tiers/{uuid}` | `CPQ.User`, `DealDesk`, `SalesVP`, `CFO`, `Admin`, `Internal.Invoke` | Returns schedule DTO within caller's JWT `tid`. Cross-tenant or missing UUID returns `404`. |
| `GET /api/v1/pricing/rate-tiers/resolve` | `CPQ.User`, `DealDesk`, `SalesVP`, `CFO`, `Admin`, `Internal.Invoke` | Resolves the active schedule for `(productExternalId, metricCode, currencyCode, asOfDate)` within caller's JWT `tid`. Returns `200` or `404`. |
| `POST /api/v1/pricing/rate-tiers/evaluate` | `CPQ.User`, `DealDesk`, `SalesVP`, `CFO`, `Admin`, `Internal.Invoke` | Evaluates an explicit `scheduleUuid` or resolves the active schedule for `(productExternalId, metricCode, currencyCode, asOfDate)` + `estimatedQuantity` within caller's JWT `tid`. Returns `200` `RateTierEvaluationResponse` (`PriceElement`s, tier breakdown, `totalAmount`, `traceDigest`, `scheduleUuid`, `scheduleVersion`), `400 INVALID_USAGE_QUANTITY`, or `404`. |

**Fail-Closed Tenant Isolation:**
- Tenant identity is derived exclusively from the verified JWT `tid` claim — never from request body `tenantId` or unverified headers.
- Missing, blank, or non-UUID `tid` fails closed with HTTP `403 TENANT_REQUIRED`.
- Cross-tenant schedule lookups or evaluations by UUID return HTTP `404` (no existence oracle).

---

## 6. Quoting-to-`BC-09-03` (`DRG-471`) Handoff Boundary

- At quoting time, `DRG-337` resolves and evaluates the active `RateTierSchedule` and returns the pinned **`(rateScheduleUuid, rateScheduleVersion)`** alongside the rated `PriceElement`s, tier definitions, `tierModel`, `metricCode`, `currencyCode`, and `traceDigest`.
- When a quote is accepted and activated into a subscription/commitment line, the pinned `(rateScheduleUuid, rateScheduleVersion)` snapshot (immutable tier schedule fields) is carried forward as the contracted rating input for `BC-09-03` (`DRG-471`).
- `contract-asset-management` runs `RateUsage(period)` deterministically over ingested `DRG-470` period readings using that pinned snapshot — with **zero** cross-service database reads into `pricing.*` (`ADR-008`) and **zero** reliance on mutable live price-book state at period close.

---

## 7. Standing Holds Preserved

Accepting and implementing this REQ does **not** lift any unsigned-off repository hold:
- `approvals.legacy-local-read-enabled=true` (`ADR-005`)
- All `opencrm.jev.*.enabled=false` (`ADR-014` / `ADR-015`)
- `opencrm.pricing.ramp.enabled=false` and `opencrm.pricing.metrics.acv-version=legacy` (`ADR-023` D-03/D-06/D-09)
- `opencrm.saga.enabled=false` (G03)
- `opencrm.outbox.relay.enabled=false` (`ADR-025` D-07)
- `opencrm.crm.*.kafka.enabled=false`
- `frontend/proxy.conf.json` (`:8080`) and zero NgRx
