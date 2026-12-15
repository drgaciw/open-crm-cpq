# Shared Non-Functional Requirements: Pricing Engine (`NFR-PRC-1..6`)

**ID:** NFR-PRC-SHARED  
**Story:** `DRG-1022` (`[Pricing F12]` Shared Pricing NFR Baseline across all 14 pricing strategies)  
**Grounded Base SHA:** `2f514f62` (`factory/20261207-123040/integration`)  
**Status:** Enforced Baseline for `NFR-PRC-1`, `NFR-PRC-2`, `NFR-PRC-3`, `NFR-PRC-4`, and `NFR-PRC-6`; **`NFR-PRC-5` Performance Targets remain `NEEDS_OWNER (drg)`** (per `DEC-030` non-invention rule — zero SLA numbers invented).  
**Related:** [REQ-usage-tier-rating.md](./REQ-usage-tier-rating.md), [REQ-price-ramping.md](./REQ-price-ramping.md), [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md), [ADR-006](../adr/ADR-006-entities-never-at-api-boundary.md), [ADR-016](../adr/ADR-016-identity-authentication-service-trust.md), [ADR-023](../adr/ADR-023-price-ramp-schedule-model.md).

> **Honest Disclosures (`2f514f62`):**
> - **Notion MCP:** Notion sync returned `401 unauthorized` during Sprint 2; this repository document is the versioned specification until Notion credentials are restored by the owner (`drg`).
> - **GitNexus:** `.gitnexus/` is absent in this isolated worker checkout (`GITNEXUS_ABSENT`); every `path:line` citation below was verified directly against `git show 2f514f62:<path>`.
> - **Standing Holds Preserved:** This specification authorizes no runtime flag flips (`opencrm.pricing.ramp.enabled=false`, `opencrm.jev.*.enabled=false`, `approvals.legacy-local-read-enabled=true`).

---

## 1. Scope — Applicability Across All 14 Pricing Strategies

The six shared requirements (`NFR-PRC-1` through `NFR-PRC-6`) govern every pricing path owned by `pricing-service` (and pricing-coupled evaluators in `contract-asset-management`), spanning all 14 pricing strategies in the CPQ pricing portfolio:

| # | Pricing Strategy / Capability | Primary Implementation Anchor (`2f514f62`) |
|---|---|---|
| 1 | Base / List Price Resolution | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:40-44` |
| 2 | Account-Specific Contracted Pricing | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:47-55` |
| 3 | Volume / Tier Discount Stage (`BC-03-05`) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:58-70` |
| 4 | Adjustment Rules (`PERCENT`/`AMOUNT` Discount & Surcharge) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:73-100` |
| 5 | Cost-Basis Margin Governance & Guidance Bands (`DRG-438`) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:103-125`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/margin/MarginGovernance.java:39-145` |
| 6 | Multi-Period Price Ramping (`ADR-023` / `DRG-336`, held `flag=false`) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/PricingExecutionService.java:168-195` |
| 7 | Usage-Tier Rating (`GRADUATED`, `VOLUME`, `STAIRSTEP`, `DRG-337`) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ratetier/RateTierEvaluator.java:260-340` |
| 8 | Renewal Uplift & As-Of List Pricing (`DRG-549` / `DRG-539`) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalUpliftResolver.java:21-100`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalResolveService.java:17-57` |
| 9 | Mid-Term Amendment Pricing (`RETAIN_CONTRACTED`, `LIST`, `OVERRIDE`, `DRG-550`) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:41-260` |
| 10 | Perpetual-Linked Maintenance & Reinstatement Pricing (`DRG-571`) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:41-260` |
| 11 | On-Prem-to-SaaS Conversion Pricing & Credit Stack (`DRG-573`) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:39-240` |
| 12 | Continuation Evaluation & ARR Bridge (`DRG-974`) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/continuation/ContinuationEvaluationService.java:1-40`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/arrbridge/ArrBridgeCalculatorService.java:1-40` |
| 13 | Effective-Dated Currency Rates & Multi-Currency Safety (`DRG-1022`) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRounding.java:13-65`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRateService.java:23-85` |
| 14 | Simulation, Bulk Simulation & Commercial Decision Snapshots (`DRG-612`) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/PricingExecutionService.java:254-305`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/decision/CommercialDecisionSnapshotService.java:51-230` |

---

## 2. `NFR-PRC-1` — Determinism & Replayability

### Requirement
Given identical pinned commercial inputs (line items, quantities, effective/as-of dates, pinned price book versions, active rule/policy versions, and currency code), every pricing strategy MUST produce byte-identical monetary outputs, identical waterfall/breakdown ordering, and an identical SHA-256 `traceDigest` / `snapshotDigest` across arbitrary repeated executions and across arbitrary input list orderings where canonical ordering applies. Floating-point (`float`/`double`) arithmetic is strictly forbidden in monetary calculations.

### Current Code Grounding (`2f514f62`)
- **Pure `BigDecimal` & Deterministic Tie-Breaking:**
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:22-26` carries intermediate unit prices at `SCALE = 6` (`RoundingMode.HALF_UP`) and margin fractions at `MARGIN_SCALE = 4`.
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:73-76` sorts adjustments deterministically by `priority` descending, then `ruleId` ascending.
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ratetier/RateTierEvaluator.java:294-328` evaluates exact half-open intervals `[0, U_1]` and `(L_k, U_k]` and computes a canonical SHA-256 `traceDigest` (`computeTraceDigest`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ratetier/RateTierEvaluator.java:362`).
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/config/PricingClockConfig.java:8-15` injects UTC `Clock` so live runs and replay runs never depend on ambient JVM timezone state.
- **Calculation Trace Replay (`DRG-311`):**
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/PricingExecutionService.java:203-214` replays a persisted `CalculationTrace` using `Clock.fixed(trace.pricedAt(), zone)` and the recorded `priceBook` + `contractedPrices` inside a read-only transaction without writing a new audit row.
- **Wave 31 (`W31.2`) 100-Replay Determinism Test Coverage:**
  - Amendment pricing: `backend/services/pricing-service/src/test/java/com/opencrm/pricing/amendment/AmendmentPricePolicyServiceTest.java:253-290` asserts 100 identical replays and SHA-256 `traceDigest` stability.
  - Maintenance pricing: `backend/services/pricing-service/src/test/java/com/opencrm/pricing/maintenance/MaintenancePricingServiceTest.java:350-382` asserts 100 identical replays and SHA-256 `traceDigest` stability.
  - Conversion pricing: `backend/services/pricing-service/src/test/java/com/opencrm/pricing/conversion/ConversionPricingServiceTest.java:375-389` asserts 100 identical replays and SHA-256 `traceDigest` stability.
  - Usage-tier rating: `backend/services/pricing-service/src/test/java/com/opencrm/pricing/ratetier/RateTierDeterminismAndParityTest.java:37-85` verifies exact boundary parity across `GRADUATED`, `VOLUME`, and `STAIRSTEP` and digest invariance across reordered input tiers.

---

## 3. `NFR-PRC-2` — ISO 4217 Rounding Matrix & Currency Integrity

### Requirement
Apply the rounding policy pinned to the pricing strategy and version. For ISO-based amounts use `Currency.getDefaultFractionDigits()` and the configured rounding mode (default `HALF_UP`). Preserve intermediate unit prices and rates until the applicable rounding point. Reject blank, unknown or minor-unit-less currencies and unsupported currency/version combinations. A rounding policy never authorizes currency conversion.

### Usage-tier precision and replay (DRG-1022 and DRG-1024, Dec 11 amendment)

Pricing and Contract Asset Management (CAM) must use the same schedule, currency and rounding policy for an estimate and its actual usage. Keep the signed version on existing schedules and periods. Never reinterpret their history by applying a newer policy during replay.

| Strategy | Policy | Currency and precision | Rounding point and expected result |
|---|---|---|---|
| Graduated usage | `v1`, signed REQ-PRC-002 | USD, unit rates scale 4, amounts scale 2 | Round each tier `HALF_UP` before summing. Two USD 0.005 slices give USD 0.02. Rounding the aggregate would give USD 0.01. |
| Volume and stairstep usage | `v1`, signed REQ-PRC-002 | USD, unit rates scale 4, amounts scale 2 | Round the selected tier charge or flat fee `HALF_UP`. At 6,500 units the signed fixtures yield USD 325.00 volume, USD 250.00 stairstep and USD 495.00 graduated. |
| Graduated, volume and stairstep usage | `v2`, ISO minor units | JPY scale 0, USD scale 2, KWD scale 3 | Apply the currency precision to the tier amount. JPY 3023.4875 becomes 3023 and KWD 12.3456 becomes 12.346 with `HALF_UP`. |

The persistence contract for pricing V27 and CAM V1_46 uses `rounding_policy_version` on the schedule and rated period. Preserve 17 integer digits and four fractional digits in `rate_tiers.flat_fee` and `rated_usage_periods.rated_amount` using `numeric(21,4)`. Storage scale does not determine the rounding point. Refuse rollback to `numeric(19,2)` if a row has a non-`v1` policy or would lose precision. See [usage-tier rating](./REQ-usage-tier-rating.md) for the schedule contract.

### ISO 4217 Rounding Matrix (`CurrencyRounding`)

| Currency | ISO 4217 Minor Units | Default `RoundingMode` | Example Unrounded Amount | Rounded Output | Verification Anchor (`2f514f62`) |
|---|---:|---|---|---|---|
| `JPY` | `0` | `HALF_UP` | `3023.4875` | `3023` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRounding.java:38-64`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/amendment/AmendmentPricePolicyServiceTest.java:257-259` |
| `USD` / `EUR` / `GBP` | `2` | `HALF_UP` | `99.9999` | `100.00` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRounding.java:38-64`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/amendment/AmendmentPricePolicyServiceTest.java:269-276` |
| `KWD` / `BHD` / `OMR` | `3` | `HALF_UP` | `10.1235` | `10.124` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRounding.java:38-64`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/amendment/AmendmentPricePolicyServiceTest.java:279-281` |
| Unknown / Blank / Minor-Unit-Less (`XAU`) | Refused | N/A | N/A | `IllegalArgumentException` / `422` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRounding.java:42-57` |

### Wave 31 (`W31.2`) Resolution & Remaining Precision Notes (`2f514f62`)
- **Central Rounding Component:** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRounding.java:13-65` and `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRoundingProperties.java:15-19` provide injectable ISO 4217 rounding with `HALF_UP` default.
- **Wave 31 (`W31.2`) Fixed Scale-2 Resolution:** Hardcoded scale-2 monetary rounding was replaced with `CurrencyRounding` across:
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:63-85` and `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:413` (`money(BigDecimal, String)`), verified in `backend/services/pricing-service/src/test/java/com/opencrm/pricing/amendment/AmendmentPricePolicyServiceTest.java:253-289`.
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:55-70` and `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:333`, verified in `backend/services/pricing-service/src/test/java/com/opencrm/pricing/maintenance/MaintenancePricingServiceTest.java:350-381`.
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:50-65` and `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:299`, verified in `backend/services/pricing-service/src/test/java/com/opencrm/pricing/conversion/ConversionPricingServiceTest.java:375-388`.
- **Stage & Rate-Tier Precision Notes (Honest As-Built Disclosure):**
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:19-25` intentionally leaves currency minor-unit rounding to the caller while carrying unit prices at scale `6` (`HALF_UP`).
  - The historical usage-tier scale-2 rule is preserved by the signed version above. Renewal uplift has a separate precision contract.
- **No Silent Currency Conversion:**
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/lines/PriceLinesCurrencyCheck.java:16-45` fails closed (`422`) on any list-price currency mismatch.
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:186-191` fails closed (`422 PRICEBOOK_CURRENCY_MISMATCH`) if a resolved as-of price book currency differs from the request currency.
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRateService.java:23-85` stores manually entered, effective-dated rates (`scale 6` exact, GIST non-overlapping windows) and fails closed (`404`) when no rate exists for `asOf`.

---

## 4. `NFR-PRC-3` — Tenancy & Security

### Requirement
Every `pricing-service` HTTP route MUST be governed by an explicit authorization rule in the single Spring Security `SecurityFilterChain` (via `@Bean OpenCrmSecurityCustomizer`; zero second `SecurityFilterChain` or `@EnableWebSecurity`). Tenant and actor identities MUST be derived exclusively from verified JWT claims (`tid`, `oid`/`sub`/`azp`), never from request bodies or unverified headers, and zero hardcoded `"system"` actor fallbacks are permitted.

### Current Code Grounding (`2f514f62`)
- **Single Chain + Automated Route Inventory Gate:**
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/config/PricingRoleSecurityConfiguration.java:32-75` defines core role rules (`CPQ.User`, `DealDesk`, `SalesVP`, `CFO`, `Admin`, `Internal.Invoke`) using `@Bean OpenCrmSecurityCustomizer`.
  - Feature-scoped security customizers (`AmendmentPricePolicySecurityConfiguration`, `MaintenancePricingSecurityConfiguration`, `ConversionPricingSecurityConfiguration`, `CalculationTraceSecurityConfiguration` at `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/CalculationTraceSecurityConfiguration.java:14-24`) register disjoint matchers on the same chain.
  - `backend/services/pricing-service/src/test/java/com/opencrm/pricing/config/PricingRoleSecurityTest.java:56-132` and `backend/services/pricing-service/src/test/java/com/opencrm/pricing/config/PricingRoleSecurityTest.java:328` (`everyRouteHasARule()`) enforce at unit-test time that every `@RestController` endpoint in `com.opencrm.pricing` has an explicit RBAC rule outside `dev` mode.
- **Tenant & Actor Isolation:**
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/decision/CommercialDecisionSnapshotService.java:53-61` and `backend/services/pricing-service/src/main/java/com/opencrm/pricing/decision/CommercialDecisionSnapshotService.java:84-89` reject missing tenant (`TENANT_REQUIRED`), missing actor (`ACTOR_REQUIRED`), and generic `"SYSTEM"` actor literals, scoping all reads and digest checks by `(id, tenantId)` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/decision/CommercialDecisionSnapshotService.java:221-227`).
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/PricingExecutionService.java:744-746` records `executedBy` strictly from `SecurityUtils.getCurrentCaller()` (never from request body).
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/RestApprovalRefVerifier.java:27-62` authenticates outbound `DRG-1007` verification calls to `approval-routing` strictly with `OutboundAuth.serviceToken()` (`Internal.Invoke`) and checks strict tenant equality (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/RestApprovalRefVerifier.java:114-117`).

---

## 5. `NFR-PRC-4` — Audit, Provenance & Immutability

### Requirement
Every live pricing execution and every confirmed commercial decision MUST write an immutable, tamper-evident audit artifact capturing pinned inputs, outputs, versions, actor, UTC timestamp, and SHA-256 digest. Audit persistence failure on a live execution MUST fail closed rather than silently returning an unaudited price. Preview/simulation endpoints MUST remain side-effect-free.

### Current Code Grounding (`2f514f62`)
- **Live Execution Audit (`PricingAuditLog` + `CalculationTrace`):**
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/PricingAuditLog.java:14-90` stores immutable `inputSnapshot`, `outputSnapshot`, `waterfallTrace`, `executedAt`, `executedBy`, `configHash`, `priceBookVersion`, `procedureVersion`, gzip-compressed `calculationTrace`, and `traceSha256`.
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/PricingExecutionService.java:716-765` persists `PricingAuditLog` on live `execute(...)` calls and fails closed (`AUDIT_PERSISTENCE_FAILED`) on serialization failure; `simulate(...)` and `simulateBulk(...)` run inside `@Transactional(readOnly = true)` with `persistAudit = false` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/PricingExecutionService.java:254-275`).
- **Append-Only Commercial Decision Snapshots (`DRG-612`):**
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/decision/CommercialDecisionSnapshotService.java:51-59` enforces `PREVIEW_CANNOT_CONFIRM`, `IDEMPOTENCY_CONFLICT`, and 7-year default retention (`DEFAULT_RETENTION_DAYS = 2555`).
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/decision/CommercialDecisionSnapshotService.java:148-220` executes snapshot writes in `PROPAGATION_REQUIRES_NEW` and recovers concurrent unique-constraint races (`DataIntegrityViolationException`) in a fresh read-only `REQUIRES_NEW` transaction returning either idempotent replay or `409 IDEMPOTENCY_CONFLICT`.
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/decision/CommercialDecisionSnapshotService.java:229-230` exposes `verifyDigest(tenantId, id)` for tamper detection.
- **Override Evidence & `DRG-1007` Verification:**
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:213-241` requires `legalOverridePermitted=true`, all V14 evidence fields (`overrideActor`, `overrideReasonCode`, `overrideValue`, `approvalRef`), and live `VALID_APPROVED` verification against `approval-routing` before emitting `OverrideEvidence` and SHA-256 `traceDigest`.

---

## 6. `NFR-PRC-5` — Performance & Capacity Targets (`NEEDS_OWNER (drg)`)

> **Mandatory Non-Invention Notice (`DEC-030`):** Numeric latency, throughput, concurrency, and batch-size SLAs are **business/operational commitments that only the project owner (`drg`) may set**. No numbers are invented below; each blank requires explicit owner sign-off before load-test gating is wired into CI.

| Metric | Target | Status | Existing Implementation Guard (`2f514f62`) |
|---|---|---|---|
| Single-quote `POST /api/v1/pricing/execute` latency | `p95 <= ___ ms`, `p99 <= ___ ms` | **`NEEDS_OWNER (drg)`** | Execution time recorded per call in `PricingAuditLog.executionTimeMs` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/PricingAuditLog.java:55-56`) |
| Large 500-line quote evaluation latency | `<= ___ s` | **`NEEDS_OWNER (drg)`** | See the offline service measurements below |
| Peak concurrent pricing users / sustained RPS | `___ concurrent users` / `___ req/s` | **`NEEDS_OWNER (drg)`** | Stateless JVM services; connection pool & container sizing await owner capacity target |
| Bulk simulation (`POST /api/v1/pricing/simulate/bulk`) batch cap & latency | `max ___ contexts`, `<= ___ s` | **`NEEDS_OWNER (drg)`** | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/PricingExecutionService.java:272-305` runs read-only with per-context isolation and sums `totalExecutionTime` |
| Calculation trace compressed size ceiling | Configured via `maxTraceCompressedBytes` (`TRACE_OVERFLOW` header-only fallback) | Guard implemented; production byte cap **`NEEDS_OWNER (drg)`** | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/PricingExecutionService.java:728-732` logs `TRACE_OVERFLOW` and preserves header metadata when exceeded |
| Outbound verification timeout budget (`DRG-1007`) | Connect `2s` / Read `3s` (implemented safety bound; SLA alignment **`NEEDS_OWNER (drg)`**) | Safety bound landed | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/RestApprovalRefVerifier.java:33-34` |

### Observations from 2026-12-15 (DRG-1022)

The [offline benchmark](../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/nfr/PricingThroughputMeasurementTest.java) ran against service code at `dfa6a294f` on a shared Linux x86-64 host (AMD Ryzen AI Max+ 395, 32 logical CPUs, Temurin 25.0.5.1). Each case used 10 serial warmups followed by 100 calls on two worker threads. Peak counts overlap of service calls. The percentile values are nearest ranks in milliseconds per call, including the entire batch for bulk.

| Service method | Quotes × lines per call | Observed peak in flight | p50 ms | p95 ms | p99 ms |
|---|---:|---:|---:|---:|---:|
| `execute` | 1 × 1 | 2 | 0.655 | 1.664 | 3.236 |
| `execute` | 1 × 500 | 2 | 1.898 | 4.896 | 7.615 |
| `simulateBulk` | 10 × 50 | 2 | 0.939 | 1.672 | 5.043 |

Each quote uses distinct subscription SKUs at USD 100 × 5 units, a 12-month term, a pinned Dec 11 UTC clock and no active rules. The test checks that even a requested promotion leaves `promotionsEnabled=false`. Promotion eligibility, stacking, duration and reversal terms remain open.

The timer uses `System.nanoTime()` around pricing, excluding request construction, queueing and assertions. Validation, waterfall calculation, financial metrics and execute trace generation run locally. Customer, catalog, price book and audit storage use test doubles. Bulk writes no audits. These observations exclude HTTP, database I/O, network latency and live rule evaluation. They establish no production latency, user capacity or batch limit. Decision 13 remains `NEEDS_OWNER`. CI checks prices, result counts, audit writes and promotion exclusion without any timing threshold.

Reproduce with JDK 25 and a populated local Maven cache from the repository root. Read the three `DRG-1022` lines from the focused test run.

```sh
cd backend
./mvnw -o -B -ntp -Punit-tests -pl services/pricing-service -am -Dtest=PricingThroughputMeasurementTest -Dsurefire.failIfNoSpecifiedTests=false test
```

---

## 7. `NFR-PRC-6` — Failure Modes & Fail-Closed Semantics

### Requirement
Every pricing strategy MUST fail closed with a structured `ApiResponse` error payload (`errorCode`, `message`, `traceId`) whenever a required commercial basis, rate, policy parameter, currency match, tenant claim, or approval reference is missing, ambiguous, out-of-slice, or unreachable. Pricing MUST NEVER fabricate defaults (e.g., 20% maintenance, 2.5x spend-parity multiple, fallback from `LIST` to contracted rate, or accepting unverified `approvalRef`).

### Current Code Grounding (`2f514f62`)
- **Uniform Error Envelope:** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/config/GlobalExceptionHandler.java:30-100` translates `ResourceNotFoundException` (`404 RESOURCE_NOT_FOUND`), `BusinessException` (domain `HttpStatus` + `errorCode`), and `MethodArgumentNotValidException` (`422`) into `ApiResponse` with MDC `traceId`.
- **Fail-Closed Refusal Matrix:**
  - Missing `maintenancePercent` across all 5 precedence rungs -> `422 MAINTENANCE_PERCENT_REQUIRED` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:106-112`, never inventing `20%`).
  - Lapsed maintenance when reinstatement is disabled (default OFF) -> `422 REINSTATEMENT_NOT_ENABLED` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingService.java:260-264`).
  - Missing `spendParityMultiple` -> `422 SPEND_PARITY_MULTIPLE_REQUIRED` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:105-109`, never inventing `2.5x`).
  - Missing `targetListUnitPrice` -> `422 UNRESOLVED_BASIS` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingService.java:122-126`).
  - Amendment `LIST` lookup miss, client absent, or transport error -> `422 UNRESOLVED_BASIS` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:154-185`, zero fallback to contracted rate).
  - Amendment `OVERRIDE` without `legalOverridePermitted=true`, V14 fields, or verified `VALID_APPROVED` `approvalRef` -> `422 OVERRIDE_LEGAL_PERMISSION_REQUIRED` / `OVERRIDE_V14_FIELDS_REQUIRED` / `APPROVAL_REF_NOT_FOUND` / `APPROVAL_REF_TENANT_MISMATCH` / `APPROVAL_REF_NOT_APPROVED` / `APPROVAL_REF_SUPERSEDED` / `APPROVAL_VERIFIER_UNAVAILABLE` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:213-241` and `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:325-380`).
  - Negative `ONE_TIME` amendment quantity/amount -> `422 NEGATIVE_ONE_TIME_FORBIDDEN` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:135-138` and `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:255-258`).
  - Out-of-slice renewal mode (`OVERRIDE`, `UPLIFT_AMT`, `RENEGOTIATE`) -> `422 MODE_OUT_OF_SLICE` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalResolveService.java:47-51`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalUpliftResolver.java:58-64`).
  - Out-of-bounds usage quantity on bounded top tier -> `400 INVALID_USAGE_QUANTITY` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/ratetier/RateTierEvaluator.java:315-328`).
  - Bulk simulation per-context failure isolation -> catches `BusinessException` per context and marks only that context `success=false` without aborting sibling contexts (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/PricingExecutionService.java:277-294`).
