# DRG-283 & DRG-336 Pricing Acceptance Verification Report

- **Run ID:** `20261207-123040` (Wave 01 `W01.2` baseline verification by `w02` + Wave 02 `W02.1` `GAP-01` closure & re-verification by `w01`)
- **Verified Git SHA:** `08f9ba6f1d59a9ba87df8069e8e3e8ec4ebe1fba` (Wave 01 baseline) → `945b12c0d0ee68509823d79c5d89844db1f47a5f` + `W02.1` fix on `factory/20261207-123040/w01`
- **Verification Date:** `2026-12-07`
- **Verification Mode:** Wave 01 read-only code audit + live Maven unit & PostgreSQL Testcontainers integration execution; Wave 02 targeted `DEC-003 GAP-01` fix in `pricing-service` + full `pricing-service` unit & PostgreSQL 16 integration re-verification
- **Governance Frame:** `DEC-001` (Gate 0, Gate 2 G2.1/G2.2/G2.4, Gate 3), `DEC-002` (`OD-03c`), `DEC-003` (`GAP-01` fix / `GAP-02` defer / `DRG-337` hold), `ADR-023` (Accepted), `REQ-price-ramping.md`, `story-drg-336-ramp-pricing-decision-brief.md`, `delegated-drg-311-decisions-2026-12-05.md`, `delegated-drg-449-decisions-2026-12-05.md`
- **Host Environment:** Temurin Java 25 (`/home/nimo/.local/share/jdks/temurin-25`), Docker `29.9.3` (Testcontainers PostgreSQL `postgres:16-alpine`). Shared Maven libraries pre-installed in `~/.m2` (`mvnw install` skipped per orchestrator ruling).
- **GitNexus Disclosure:** `.gitnexus/` is not present inside isolated worktrees (`w02` / `w01`). All symbol callers and references for `LineWaterfall` and `WaterfallExplainService` (and all standing holds) were verified directly via source reads and `rg`.

---

## Executive Verdict

| Scope | Executable Evidence | Code Audit Verdict | Sign-Off / Governance Status |
|---|---|---|---|
| **DRG-283** (Pricing Epic: deterministic replay, identical `PriceElement`s, per-line traces) | Wave 02 post-fix: **965/965** full `pricing-service` unit PASS (**256/256** targeted suite PASS) + **5/5** `CalculationTraceIntegrationTest` PostgreSQL 16 IT PASS (plus Wave 01 **1/1** `PricingProcedureApiIntegrationTest` & **11/11** `EvidenceChain*` PASS) | **PROVEN — `GAP-01` CLOSED (Wave 02, `DEC-003`); 2 Documented Architectural Boundaries Remain Disclosed** | Bit-exact replay (101 golden scenarios untouched + 107 DRG-311 replay tests + 5 PostgreSQL ITs), DRG-432 `WaterfallExecutor`/`PriceElement` (29 tests), and per-line `explainLine` attribution for both ramp AND flat lines (`LineWaterfall` derivation over recorded `CalculationTrace` / `outputSnapshot`) all pass with zero golden-fixture drift. |
| **DRG-336** (BC-03-09: Ramp pricing per term period through quote flow) | **143/143** `quote-service` tests PASS (118 unit + 25 PostgreSQL IT) + **37/37** ramp/governance + **55/55** AC-07/D-03/DRL unit tests PASS | **R1 Functional Criteria Proven; Zero Blocking Functional Defects; `GAP-02` DEFERRED (`DEC-003`, `OQ-336-10`)** | All R1 acceptance scenarios (`AC-01`..`AC-04`, `AC-07`..`AC-09`), `RampPricingStartup` coupling guard, quote-to-pricing-to-`QuoteAccepted` snapshot flow, and all standing holds (`opencrm.pricing.ramp.enabled=false`, `acv-version=legacy`, `margin.source=placeholder`) are verified intact. Formal Linear Done and enablement remain gated on `OQ-336-1..12`, `DRG-614`, and `DRG-339`. |

**Grand Total Tests Executed:** Wave 01 baseline **512 / 512 PASS** + Wave 02 `W02.1` post-fix verification **965 / 965** full `pricing-service` unit PASS + **5 / 5** `CalculationTraceIntegrationTest` PostgreSQL 16 IT PASS (0 failures, 0 errors, 0 skipped).

---

## 1. Executed Maven Commands & Exact Test Results

All commands were executed from `/home/nimo/worktrees/factory-live/open-crm-cpq/20261207-123040/w02/backend`.

### Command 1 — `pricing-service` Unit Tests (Plan `W01.2` Required Suite)

```bash
JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test \
  -pl services/pricing-service \
  -Dtest="DeterministicReplayGoldenMasterTest,CalculationReplayServiceTest,CalculationTraceCodecTest,CalculationTraceControllerTest,WaterfallExecutorTest,PricingProcedureServiceTest,PriceLinesTraceCaptureTest,PricingWaterfallStepsTest,WaterfallExplainServiceTest,WaterfallExplainTraceTest,MetadataStableOrderSerializationTest,PricingRampEngineTest,PeriodGovernanceTest"
```

- **Result:** `BUILD SUCCESS` — **Tests run: 308, Failures: 0, Errors: 0, Skipped: 0** (19.310 s; zero Testcontainers launched).

| Test Class | Display Name | Tests | Pass | Fail / Err / Skip | Time |
|---|---|---:|---:|---:|---:|
| `DeterministicReplayGoldenMasterTest` | `com.opencrm.pricing.execution.DeterministicReplayGoldenMasterTest` | 101 | 101 | 0 / 0 / 0 | 4.744 s |
| `CalculationReplayServiceTest` | `DRG-311 calculation trace capture and replay` | 107 | 107 | 0 / 0 / 0 | 5.149 s |
| `CalculationTraceCodecTest` | `DRG-311 calculation trace codec` | 7 | 7 | 0 / 0 / 0 | 0.315 s |
| `CalculationTraceControllerTest` | `DRG-311 replay endpoint` | 2 | 2 | 0 / 0 / 0 | 0.045 s |
| `WaterfallExecutorTest` | `DRG-432 waterfall executor and stages` | 21 | 21 | 0 / 0 / 0 | 0.018 s |
| `PricingProcedureServiceTest` | `DRG-432 define and release pricing procedures` | 7 | 7 | 0 / 0 / 0 | 0.132 s |
| `PriceLinesTraceCaptureTest` | `DRG-311 PriceLines records the configuration hash in the trace` | 1 | 1 | 0 / 0 / 0 | 0.070 s |
| `PricingWaterfallStepsTest` | `Pricing waterfall steps` | 4 | 4 | 0 / 0 / 0 | 0.232 s |
| `WaterfallExplainServiceTest` | `com.opencrm.pricing.execution.WaterfallExplainServiceTest` | 13 | 13 | 0 / 0 / 0 | 1.328 s |
| `WaterfallExplainTraceTest` | `DRG-311 explain over compressed and legacy traces` | 6 | 6 | 0 / 0 / 0 | 0.025 s |
| `MetadataStableOrderSerializationTest` | `com.opencrm.pricing.waterfall.MetadataStableOrderSerializationTest` | 2 | 2 | 0 / 0 / 0 | 0.007 s |
| `PricingRampEngineTest` | `com.opencrm.pricing.ramp.PricingRampEngineTest` | 13 | 13 | 0 / 0 / 0 | 0.157 s |
| `PeriodGovernanceTest` | `com.opencrm.pricing.ramp.PeriodGovernanceTest` | 24 | 24 | 0 / 0 / 0 | 0.506 s |
| **Subtotal** | | **308** | **308** | **0 / 0 / 0** | |

*Golden corpus verified (`backend/services/pricing-service/src/test/resources/fixtures/pricing/replay/`):* `scenarios.json` contains exactly **100** scenarios (10 each of `DISCOUNT`, `FLAT`, `OVERRIDE`, `PROMOTION`, `RAMP_ABSOLUTE`, `RAMP_DISCOUNT`, `RAMP_VOLUME`, `STAIRSTEP`, `TIERED`, `VOLUME`), and `multiline-scenarios.json` contains **1** multi-line scenario (`ML-001-RAMP_FLAT_RAMP`).

---

### Command 2 — `pricing-service` Integration Tests (Plan `W01.2` Required Suite, Docker PostgreSQL 16)

```bash
JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Pintegration-tests test \
  -pl services/pricing-service \
  -Dtest="CalculationTraceIntegrationTest,PricingProcedureApiIntegrationTest"
```

- **Result:** `BUILD SUCCESS` — **Tests run: 6, Failures: 0, Errors: 0, Skipped: 0** (54.953 s; PostgreSQL `16.16` via Testcontainers).

| Test Class | Display Name | Tests | Pass | Fail / Err / Skip | Time |
|---|---|---:|---:|---:|---:|
| `CalculationTraceIntegrationTest` | `DRG-311 calculation trace on PostgreSQL` | 5 | 5 | 0 / 0 / 0 | 44.09 s |
| `PricingProcedureApiIntegrationTest` | `com.opencrm.pricing.procedure.PricingProcedureApiIntegrationTest` | 1 | 1 | 0 / 0 / 0 | 3.660 s |
| **Subtotal** | | **6** | **6** | **0 / 0 / 0** | |

---

### Command 3 — `pricing-service` Supplementary AC-07 & ADR-023 D-03 Unit Tests

```bash
JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test \
  -pl services/pricing-service \
  -Dtest="PricingExecuteGoldenFixtureTest,AcvVersionFloorTest,MetricsCalculatorTest,PricingDrulesGoldenFixtureTest"
```

- **Result:** `BUILD SUCCESS` — **Tests run: 55, Failures: 0, Errors: 0, Skipped: 0** (9.983 s; zero Testcontainers launched).

| Test Class | Display Name | Tests | Pass | Fail / Err / Skip | Time |
|---|---|---:|---:|---:|---:|
| `PricingExecuteGoldenFixtureTest` | `Pricing execute golden fixtures (S2C-1b + T1-1)` | 5 | 5 | 0 / 0 / 0 | 0.160 s |
| `AcvVersionFloorTest` | `ADR-023 ACV floors` | 3 | 3 | 0 / 0 / 0 | 0.713 s |
| `MetricsCalculatorTest` | `Metrics Calculator` | 14 | 14 | 0 / 0 / 0 | 0.204 s |
| `PricingDrulesGoldenFixtureTest` | `Pricing DRL golden fixtures` | 33 | 33 | 0 / 0 / 0 | 1.526 s |
| **Subtotal** | | **55** | **55** | **0 / 0 / 0** | |

---

### Command 4 — `quote-service` Unit Tests (Plan `W01.2` Required Suite)

```bash
JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test \
  -pl services/quote-service \
  -Dtest="QuoteServiceRampTest,QuoteLineItemServiceRampTest,QuoteAcceptedRampSnapshotTest,QuoteDocumentRampTest,RampScheduleControllerTest,RampScheduleValidatorTest,RampEscalatorExpanderTest,RampPricingSnapshotTest,RampPricingYamlTest,QuoteServiceQuotePricedTest,EvidenceChainServiceTest,EvidenceChainControllerTest"
```

- **Result:** `BUILD SUCCESS` — **Tests run: 118, Failures: 0, Errors: 0, Skipped: 0** (10.549 s; zero Testcontainers launched).

| Test Class | Display Name | Tests | Pass | Fail / Err / Skip | Time |
|---|---|---:|---:|---:|---:|
| `QuoteServiceRampTest` | `Quote ramp stale, clone, and calculate` | 17 | 17 | 0 / 0 / 0 | 0.223 s |
| `QuoteLineItemServiceRampTest` | `Quote line ramp authoring` | 11 | 11 | 0 / 0 / 0 | 0.148 s |
| `QuoteAcceptedRampSnapshotTest` | `com.opencrm.quote.quote.QuoteAcceptedRampSnapshotTest` | 20 | 20 | 0 / 0 / 0 | 0.083 s |
| `QuoteDocumentRampTest` | `com.opencrm.quote.document.QuoteDocumentRampTest` | 4 | 4 | 0 / 0 / 0 | 0.133 s |
| `RampScheduleControllerTest` | `AC-532-8 ramp extend endpoint` | 4 | 4 | 0 / 0 / 0 | 1.033 s |
| `RampScheduleValidatorTest` | `Ramp schedule FR-02 checks` | 13 | 13 | 0 / 0 / 0 | 0.007 s |
| `RampEscalatorExpanderTest` | `Ramp escalator AC-04` | 23 | 23 | 0 / 0 / 0 | 0.015 s |
| `RampPricingSnapshotTest` | `com.opencrm.quote.ramp.RampPricingSnapshotTest` | 10 | 10 | 0 / 0 / 0 | 0.022 s |
| `RampPricingYamlTest` | `quote-service ramp flag default` | 1 | 1 | 0 / 0 / 0 | 0.003 s |
| `QuoteServiceQuotePricedTest` | `DRG-449: calculate stores line margin and emits QuotePriced` | 4 | 4 | 0 / 0 / 0 | 0.021 s |
| `EvidenceChainServiceTest` | `GetEvidenceChain(quoteId) — DRG-312 / BC-20-04` | 7 | 7 | 0 / 0 / 0 | 1.172 s |
| `EvidenceChainControllerTest` | `Evidence chain export (DRG-312 AC3)` | 4 | 4 | 0 / 0 / 0 | 0.065 s |
| **Subtotal** | | **118** | **118** | **0 / 0 / 0** | |

---

### Command 5 — `quote-service` Integration Tests (Plan `W01.2` Required Suite, Docker PostgreSQL 16)

```bash
JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Pintegration-tests test \
  -pl services/quote-service \
  -Dtest="RampSchedulePersistenceIntegrationTest,RampHttpConcurrencyIntegrationTest"
```

- **Result:** `BUILD SUCCESS` — **Tests run: 25, Failures: 0, Errors: 0, Skipped: 0** (22.108 s; PostgreSQL `16.16` via Testcontainers).

| Test Class | Display Name | Tests | Pass | Fail / Err / Skip | Time |
|---|---|---:|---:|---:|---:|
| `RampSchedulePersistenceIntegrationTest` | `com.opencrm.quote.ramp.RampSchedulePersistenceIntegrationTest` | 16 | 16 | 0 / 0 / 0 | 2.566 s |
| `RampHttpConcurrencyIntegrationTest` | `com.opencrm.quote.ramp.RampHttpConcurrencyIntegrationTest` | 9 | 9 | 0 / 0 / 0 | 17.48 s |
| **Subtotal** | | **25** | **25** | **0 / 0 / 0** | |

---

## 2. Per-Story Acceptance Traceability Matrix

### 2.1 DRG-283 (Pricing Epic — Replay Determinism, Identical `PriceElement`s, Per-Line Calculation Traces)

| Criterion | Status | Code Evidence (`file:line`) | Test Evidence | Notes / Caveats |
|---|---|---|---|---|
| **Deterministic bit-exact replay on identical inputs** | **PROVEN** | `PricingExecutionService.java:189-205,311-368` (clock pinned via `Clock.fixed`, recorded price book & contracted prices substituted on replay); `PricingLineResult.java:35` (`@JsonPropertyOrder(alphabetic = true)` on `metadata`) | `DeterministicReplayGoldenMasterTest` (101/101 PASS — 100 single-line across 10 models + `ML-001-RAMP_FLAT_RAMP`); `MetadataStableOrderSerializationTest` (2/2 PASS) | Byte-identical UTF-8 output verified across `execute()`, `simulate()`, fresh orchestrator instance, `PricingAuditLog.outputSnapshot`, and `WaterfallExplainService.explain()`. |
| **Identical `PriceElement`s on replay (DRG-311 exact value + scale comparison)** | **PROVEN (with documented DRG-432 / DRG-311 D12 boundary)** | `CalculationReplayService.java:42-176` (`replay`, `compare`, `exactlyEqual` using `BigDecimal.equals` so `10.5 != 10.50`, comparing `lineResults[i]`, `waterfall.steps[i]`, `waterfall` totals, metrics, approval, explanation codes, excluding `executionTimeMs`; read-only, writes zero audit rows); `CalculationTraceCodec.java:35-101` (`gzip+json/v1`, 256 KiB default cap, 1 MiB schema cap, `exactTreeReader`); `WaterfallExecutor.java:16-30` & `PriceElement.java:17-31` | `CalculationReplayServiceTest` (107/107 PASS); `CalculationTraceCodecTest` (7/7 PASS); `CalculationTraceControllerTest` (2/2 PASS); `CalculationTraceIntegrationTest` (5/5 PASS on Postgres 16); `WaterfallExecutorTest` (21/21 PASS); `PricingProcedureServiceTest` (7/7 PASS); `PricingProcedureApiIntegrationTest` (1/1 PASS) | **Boundary 1 (DRG-432):** `WaterfallExecutor.java:13` and `TraceVersions.java:17-20` explicitly document that `WaterfallExecutor` / `PricingProcedure` is not yet called by `/api/v1/pricing/execute`; `/execute` records `procedureVersion` as `ruleset:<id>:v<ver>:sha256:<hex>` and `CalculationReplayService` compares `/execute`'s equivalent elements (`lineResults[i]` + `waterfall.steps[i]`). **Boundary 2 (DRG-311 D12):** Replay substitutes recorded price book, contracted prices, and clock, while reading live Customer, catalog `PricingProduct`, and `Rule`/`RuleSet` to surface rule/catalog drift; D4/D5/D12/D14 remain pending owner confirmation in `delegated-drg-311-decisions-2026-12-05.md`. |
| **Trace capture on `/execute` & `PriceLines` + bounded compression + cost-scrubbed explain** | **PROVEN** | `PricingExecutionService.java:703-759` (`persistAuditLog` writes `calculation_trace`, `config_hash`, `price_book_version`, `procedure_version`, `trace_encoding`, `trace_status`, `trace_uncompressed_bytes`, `trace_sha256`, and retains legacy `waterfall_trace`); `PriceLinesTransaction.java:56-76` (passes `configurationHash` into `execute` and emits `LinesPriced` + BC-20 audit entry); `PricingAuditViews.java:42-89` (`waterfallOnly` unwraps cost-basis trace and scrubs cost keys preserving BigDecimal scale) | `PriceLinesTraceCaptureTest` (1/1 PASS); `WaterfallExplainTraceTest` (6/6 PASS); `WaterfallExplainServiceTest` (13/13 PASS); `CalculationTraceIntegrationTest` (5/5 PASS); `EvidenceChainServiceTest` (7/7 PASS); `EvidenceChainControllerTest` (4/4 PASS) | `EvidenceChainService.java:155-169` links every `CAPTURED` audit row to both `/api/v1/pricing/waterfall/{quote}?auditId={id}` and `/api/v1/pricing/traces/{id}/replay`. |
| **Every priced line carries calculation trace / waterfall attribution** | **PROVEN (`GAP-01` CLOSED in Wave 02, `DEC-003`)** | **Ramp lines (`/execute`):** `RampPeriodPricer.java:149-160` + `PricingExecutionService.java:650-673` (`lineIndex` + `productExternalId` on `PERIOD_SELECTION` & migration credit steps; `buildWaterfall` untouched). **All lines (`PriceLines` & `/execute` `explainLine`):** `LineWaterfall.java:17-64` (promoted `public`, null-guarded, preserves BigDecimal scale & zero cost keys) + `WaterfallExplainService.java:49-153` (`explainLine` returns recorded ramp slices unchanged and derives attributed `LIST_PRICE`..`NET_PRICE` steps for flat lines from recorded `CalculationTrace` / `outputSnapshot` `lineResults`, preserving 404 on out-of-range indices and legacy rows lacking `lineResults`). | `WaterfallExplainServiceTest` (17/17 PASS — +4 regression tests); `WaterfallExplainTraceTest` (8/8 PASS — +2 regression tests); `DeterministicReplayGoldenMasterTest` (101/101 PASS — asserts attributed flat steps on `ML-001-RAMP_FLAT_RAMP` interior line `1` with all 101 golden JSON files untouched); `PricingWaterfallStepsTest` (4/4 PASS); `PricingExecuteGoldenFixtureTest` (5/5 PASS); `CalculationTraceIntegrationTest` (5/5 PASS on Postgres 16) | Flat-only `/execute` quotes (`lineIndex=0`), mixed-quote trailing flat lines, and mixed-quote interior flat lines (`ML-001-RAMP_FLAT_RAMP` line `1`) now return attributed `LIST_PRICE`..`NET_PRICE` steps with exact `BigDecimal` scale (DRG-979) and zero cost-basis leakage (DRG-981), while `-1`, `>= lineResults.size()`, and legacy rows lacking `lineResults` still return 404. |
| **`QuotePriced` emission & line margin storage (DRG-449)** | **PROVEN** | `QuoteService.java:740,768,779-834` (`publishPriced` emits `QuotePriced` v1 in transaction; `lineMarginFraction` extracts `metadata.margin.marginFraction`, leaving null under placeholder) | `QuoteServiceQuotePricedTest` (4/4 PASS) | Outbox emission + line margin persistence verified; `QuotePriced` Testcontainers outbox IT remains an explicit non-goal in `delegated-drg-449-decisions-2026-12-05.md:54`. |

---

### 2.2 DRG-336 (BC-03-09 — Ramp Pricing Per Term Period Through Quote Flow)

| Requirement / AC | Status | Code Evidence (`file:line`) | Test Evidence | Notes / Caveats |
|---|---|---|---|---|
| **AC-01** (3-period absolute ramp: 50 seats, 36m, $40/$45/$50 → TCV 81,000, ACV 27,000 `term-years`, ARR 24,000, `exitArr` 30,000; single price-book resolve) | **PROVEN** | `RampPeriodPricer.java:51-98,127-175`; `MetricsCalculator.java:171-236,265-271`; `PricingExecutionService.java:355-366,405-467,650-673` | `PricingRampEngineTest#ac01AbsolutePeriods` (PASS); `PeriodGovernanceTest` (24/24 PASS) | Verifies monthly 2,000/2,250/2,500, period amounts 24,000/27,000/30,000, TCV 81,000 (rejects flat 72,000), ACV 27,000, ARR 24,000, `exitArr` 30,000, `PERIOD_SELECTION` steps, and `resolveBatch` invoked once. |
| **AC-02** (Quantity ramp period-own volume tiers: 50/100/150 named seats, list $40, 7% tier at ≥100 → unit 40.00/37.20/37.20, TCV 135,600, ACV 45,200, `exitArr` 66,960; ADR-023 D-07) | **PROVEN** | `RampPeriodPricer.java:28-31,111-125,132-144` (`namedSeatFraction`: 100→7%, 500→12%, 1000→18% for `SAAS_SEAT_NAMED` only) | `PricingRampEngineTest#ac02PeriodQuantity`, `#namedSeatThresholds` (PASS) | Explicitly asserts TCV 135,600, rejects first-period-only (144,000) and peak-for-all (133,920), and verifies `NAMED_SEAT` explanation code only on periods ≥100 seats. |
| **AC-03 / FR-01 / FR-02** (422 `RAMP_SCHEDULE_INVALID` + machine-readable reason codes on gap, overlap, term mismatch, empty period, negative value, non-recurring line types; nothing persisted) | **PROVEN (1 minor FR-02 note)** | Quote-side: `RampScheduleValidator.java:17-131` (`ALLOWED_BILLING`, `REJECTED_LINE_TYPES`, `RAMP_GAP`, `RAMP_OVERLAP`, `RAMP_TERM_MISMATCH`, `RAMP_PERIOD_EMPTY`, `RAMP_NEGATIVE_VALUE`, `RAMP_PRICE_BASIS`, `RAMP_TOO_MANY_PERIODS`, `RAMP_NOT_ALLOWED_FOR_LINE_TYPE`). Pricing-side: `RampPeriodPricer.java:43-97,182-217` + `PricingExecutionService.java:416-427` (authoritative product type check). | `RampScheduleValidatorTest` (13/13 PASS); `PricingRampEngineTest` (`rejectsScheduleOnNonRecurringLineTypes`, `rejectsScheduleWithoutRecurringBilling`, `executeRejectsScheduleOnFeeLine`, `negativeValuesAndMalformedBasisHaveDistinctReasons`, PASS); `QuoteLineItemServiceRampTest` (11/11 PASS); `QuoteServiceRampTest` (7 non-recurring/type tests, PASS) | **Minor FR-02 note:** `REQ-price-ramping.md` FR-02 mentions "at least one period is billable", whereas `RampScheduleValidator.java:91-115` and `RampScheduleValidatorTest#zeroPriceAndFullFractionAreAllowed` explicitly permit zero unit price, zero quantity, and 100% discount fraction (consistent across both services). |
| **AC-04 / FR-03 / FR-08** (Escalator expansion: 5% compounding → 40.0000/42.0000/44.1000; +$5 → 40/45/50; scale-4 half-up; stored as explicit periods) | **PROVEN** | `RampEscalatorExpander.java`; `RampScheduleController.java`; `QuoteLineItemService.java` | `RampEscalatorExpanderTest` (23/23 PASS); `RampScheduleControllerTest` (4/4 PASS); `RampSchedulePersistenceIntegrationTest` (16/16 PASS); `RampHttpConcurrencyIntegrationTest` (9/9 PASS) | Deterministic BigDecimal scale-4 HALF_UP expansion and optimistic-locking concurrency verified on real PostgreSQL 16. |
| **AC-07 / FR-11 / ADR-023 D-03** (Flat parity under `acv-version=legacy`; `term-years` fixture differs in ACV only; D-03 50k/100k floors tested both ways) | **PROVEN** | `MetricsCalculator.java:38-49,103-165,286-294`; `PricingExecutionService.java:674-691` | `PricingExecuteGoldenFixtureTest` (5/5 PASS); `PricingWaterfallStepsTest` (4/4 PASS); `AcvVersionFloorTest` (3/3 PASS); `MetricsCalculatorTest` (14/14 PASS); `PricingDrulesGoldenFixtureTest` (33/33 PASS) | `execute/01..05` keep legacy prices and ACV while populating flat `LIST_PRICE`/`BASE_PRICE`/`NET_PRICE` steps; `acv-term-years/01` differs only in ACV and cites ADR-023. |
| **AC-08 / FR-09 / ADR-023 D-06** (Flag-off returns 422 `RAMP_NOT_SUPPORTED`; quote-service refuses missing/empty `pricedPeriods` or unverified governance and persists zero totals; `RampPricingStartup` refuses `ramp.enabled=true` + `acv-version=legacy`) | **PROVEN** | `PricingExecutionService.java:322-327`; `RampPricingStartup.java:12-28`; `QuoteService.java:748,1047-1052,1316-1336` (`refuseUnpricedSchedules`); `PricingServiceClient.java:91-104` (reads 4xx body as `ApiResponse.error`) | `PricingRampEngineTest#ac08FlagOff`, `#startupRequiresTermYears`, `#committedConfigStaysOff` (PASS); `QuoteServiceRampTest#calculateWithScheduleAndNoPeriodsPersistsNothing`, `#calculateWithScheduleAndEmptyPeriodsPersistsNothing`, `#calculateFlagOffIsNotSupported` (PASS); `RampPricingYamlTest` (1/1 PASS) | Never falls back to silent flat pricing; zero `quoteRepository.save` / `quoteLineItemRepository.saveAll` calls on rejection. |
| **AC-09 / FR-07** (Replay determinism & canonical fingerprint stability; DRG-531 term-start dating & month-end anniversaries; FR-07 price-book version status) | **PROVEN (R1 scope; FR-07 BC-18 residual disclosed)** | `RampPeriodPricer.java:104-106` (ADR-023 D-04 `anchorDate.plusMonths(startMonth - 1L)` — 2027-01-31 → 02-28 → 03-31, leap 2028-02-29); `RampPricingSnapshot.java:59-120` (SHA-256 over canonical sorted JSON); `TraceVersions.java:31-49` (`pricebook:<id\|none>:sha256:<hex>`) | `PricingRampEngineTest#ac09Replay`, `#datesRampPeriodsFromTermStartDateOrClockFallback`, `#rampPeriodPricerFourArgOverloadAndMonthEndAnniversary` (PASS); `RampPricingSnapshotTest#ac09ReplaySnapshotFingerprintIsIdenticalAndSensitiveToPricedPeriods`, `#identicalNormalizedValuesReplaySameFingerprint` (PASS); `CalculationReplayServiceTest` (107/107 PASS) | DRG-311 now captures `pricebook:<id\|none>:sha256:<hex>` content digest + compressed `CalculationTrace` on `/execute`; published price-book version numbers remain deferred to BC-18 (`TraceVersions.java:17-20`, `OQ-336-4`). |
| **End-to-end quote flow (`QuoteService` → `PricingServiceClient` → `PricingExecutionService`/`RampPeriodPricer` → `QuoteAccepted` v1 snapshot + PDF)** | **PROVEN** | `QuoteService.java:714-772,836-949,1088-1148` (`calculate`, `buildPricingContext`, `toPricingLine`, `toPricingStep`, `applyPricingToLineItems`, `bindRampSnapshot`, `stampRampView`); `QuoteAcceptedKafkaEventFactory.java:30-130` (emits `eventVersion=1`, `pricing.exitArr`, `terms.termMonths`, per-line `ramp` from persisted `pricedPeriods` snapshot via `AcceptedRampSnapshots.periods`); `QuoteDocumentService` | `QuoteServiceRampTest` (17/17 PASS); `QuoteAcceptedRampSnapshotTest` (20/20 PASS); `QuoteDocumentRampTest` (4/4 PASS); `RampPricingSnapshotTest` (10/10 PASS); `RampSchedulePersistenceIntegrationTest` (16/16 PASS) | Verified that `QuoteAccepted` uses persisted priced periods (never re-reading mutated authored `rampSteps`), verifies `authoritativeProductType` from pricing-service, refuses stale/missing/corrupt snapshots, and renders ramp schedules in quote PDF. |

---

## 3. Standing Holds Verification (Gate 0 G0.2 & `OQ-336-*`)

Verified directly in committed configuration at `08f9ba6f1d59a9ba87df8069e8e3e8ec4ebe1fba`:

| Hold / Flag | File & Line | Committed Value | Status |
|---|---|---|---|
| `opencrm.pricing.ramp.enabled` (`pricing-service`) | `backend/services/pricing-service/src/main/resources/application.yml:111-114` | `false` (`max-periods: 36`) | **INTACT** (`PricingRampEngineTest#committedConfigStaysOff`) |
| `opencrm.pricing.metrics.acv-version` (`pricing-service`) | `backend/services/pricing-service/src/main/resources/application.yml:108-110` | `legacy` | **INTACT** (`PricingRampEngineTest#committedConfigStaysOff`) |
| `opencrm.pricing.margin.source` (`pricing-service`) | `backend/services/pricing-service/src/main/resources/application.yml:115-119` | `placeholder` | **INTACT** |
| `opencrm.pricing.ramp.enabled` (`quote-service`) | `backend/services/quote-service/src/main/resources/application.yml:120-123` | `false` (`max-periods: 36`) | **INTACT** (`RampPricingYamlTest#rampFlagDefaultsOff`) |
| `approvals.legacy-local-read-enabled` (`quote-service`) | `backend/services/quote-service/src/main/resources/application.yml:94-95` | `${APPROVALS_LEGACY_LOCAL_READ:true}` | **INTACT** (`RampPricingYamlTest#rampFlagDefaultsOff`) |
| `opencrm.jev.enabled` & `quote-tier-suggestion.enabled` (`quote-service`) | `backend/services/quote-service/src/main/resources/application.yml:107-118` | `${JEV_ENABLED:false}` / `${JEV_QUOTE_TIER_SUGGESTION_ENABLED:false}` | **INTACT** (`RampPricingYamlTest#rampFlagDefaultsOff`) |
| `frontend/proxy.conf.json` target | `frontend/proxy.conf.json:3,9,15,21` | `http://localhost:8080` | **INTACT** |

### Out-of-Scope Residuals Disclosed (Not Reimplemented)
Per `DEC-001` G2.2 and `story-drg-336-ramp-pricing-decision-brief.md`:
1. **DRG-311 / BC-18:** DRG-311 trace capture & replay landed (`f11a02fb`) with content-digest `priceBookVersion` (`pricebook:<id|none>:sha256:<hex>`) and `procedureVersion` (`ruleset:<id>:v<ver>:sha256:<hex>`), plus delegated decisions D4/D5/D12/D14 pending owner confirmation (`delegated-drg-311-decisions-2026-12-05.md`). Published price-book service version numbers remain deferred to BC-18 (`OQ-336-4`).
2. **DRG-614 (Backlog):** Owns non-production enablement, real Entra identity validation (superseding synthetic JWT lifecycle proof `#583`), rollback fault injection, broad UAT/chaos, independent spreadsheet reconciliation, and GA flag enablement (`OQ-336-2`, `OQ-336-3`, `OQ-336-5`, `OQ-336-6`).
3. **DRG-339 (In Progress):** Owns downstream CAM subscription schedule persistence & `RampScheduler` step application (`OQ-336-11`, `OQ-336-12`).
4. **Open Proposed Decision Forks (Not Adopted Here):** `OQ-336-1..12` (`story-drg-336-ramp-pricing-decision-brief.md`), `#803` (`DRG-534` `OQ2–OQ7`), and `#871–#874` (`DRG-633/634/635` `OQ-633/634/635-*`). Under `story-drg-336-ramp-pricing-decision-brief.md`, **further DRG-336 product code, schema migrations, and flag flips remain NO-GO** until blocking `OQ-336-*` rows close.

---

## 4. Confirmed Gaps & Wave 02 Resolution

### `GAP-01` (DRG-283) — **CLOSED (Wave 02, Task `W02.1`, `DEC-003`)**

- **Original Issue:** On `POST /api/v1/pricing/execute`, `PricingExecutionService.buildWaterfall` skips flat lines (`pricedPeriods == null`), causing `GET /api/v1/pricing/waterfall/{quoteExternalId}/lines/{lineIndex}` (`WaterfallExplainService.explainLine`) to return **404** for every flat-only quote and trailing flat line, and **`[]`** for interior flat lines (`ML-001-RAMP_FLAT_RAMP` line `1`).
- **Wave 02 Minimal Fix Implemented (`DEC-003`):**
  - Left `PricingExecutionService.buildWaterfall` and all 101 golden fixture JSON files (`fixtures/pricing/replay/expected/*.json`, `execute/01..05`) **completely untouched** (zero golden-fixture drift, zero hold flips, zero `quote-service` edits).
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/lines/LineWaterfall.java:17-64`: Promoted `LineWaterfall` and `LineWaterfall.steps(int, PricingLineResult, List<PricingWaterfallStep>)` to `public`, added null guards for `line`, `quoteSteps`, `listPrice`, `finalPrice`, `quantity`, and `contracted.unitPrice()`, preserving exact `BigDecimal` scale (DRG-979) and emitting zero cost-basis/margin keys (DRG-981).
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/WaterfallExplainService.java:32-153`: Extracted shared single-lookup `loadAudit(quoteExternalId, auditId)` and `decodeCalculationTraceResult(audit)`. In `explainLine`, existing attributed ramp-line steps in `waterfall.getSteps()` are returned unchanged; when absent, `resolveRecordedResult` reads `PricingResult.lineResults` (preferring `CAPTURED` `CalculationTrace`, falling back to `outputSnapshot`), throws `ResourceNotFoundException` (404) for `lineIndex < 0` or `>= lineResults.size()`, derives attributed flat-line steps via `LineWaterfall.steps(...)`, and preserves legacy `lineKnown` 404 behavior when no `lineResults` exist.
- **Wave 02 Post-Fix Verification Evidence (Executed on `factory/20261207-123040/w01`):**
  1. Targeted DRG-283/DRG-336 unit suite (`DeterministicReplayGoldenMasterTest` 101/101, `WaterfallExplainServiceTest` 17/17, `WaterfallExplainTraceTest` 8/8, `PricingWaterfallStepsTest` 4/4, `CalculationReplayServiceTest` 107/107, `PriceLinesTraceCaptureTest` 1/1, `PricingRampEngineTest` 13/13, `PricingExecuteGoldenFixtureTest` 5/5):
     ```bash
     cd backend && JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test \
       -pl services/pricing-service \
       -Dtest="DeterministicReplayGoldenMasterTest,WaterfallExplainServiceTest,WaterfallExplainTraceTest,PricingWaterfallStepsTest,CalculationReplayServiceTest,PriceLinesTraceCaptureTest,PricingRampEngineTest,PricingExecuteGoldenFixtureTest"
     ```
     - **Result:** `BUILD SUCCESS` — **Tests run: 256, Failures: 0, Errors: 0, Skipped: 0** (18.919 s).
  2. Full `pricing-service` Docker-free unit test suite:
     ```bash
     cd backend && JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl services/pricing-service
     ```
     - **Result:** `BUILD SUCCESS` — **Tests run: 965, Failures: 0, Errors: 0, Skipped: 0** (26.981 s; zero Testcontainers launched).
  3. PostgreSQL 16 Testcontainers integration suite (`CalculationTraceIntegrationTest`):
     ```bash
     cd backend && JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Pintegration-tests test \
       -pl services/pricing-service -Dtest="CalculationTraceIntegrationTest"
     ```
     - **Result:** `BUILD SUCCESS` — **Tests run: 5, Failures: 0, Errors: 0, Skipped: 0** (45.302 s; PostgreSQL `16.16`).
- **Regression Coverage Added:**
  - `WaterfallExplainServiceTest.java:184-289`: (a) flat-only `OVERFLOW` cost-basis-wrapped row derives attributed `LIST_PRICE`/`DISCOUNT`/`NET_PRICE` with exact `BigDecimal` scale and zero `unitCost`/`margin*` keys (both service + MockMvc HTTP 200), (b) mixed quote trailing flat line derives steps instead of 404, (c) mixed quote interior flat line derives steps instead of `[]`, (d) out-of-range (`-1`, `>= lineResults.size()`), partial-line null guard, and legacy pre-attribution rows (`#explainLineForUnknownLineIs404AndOldSnapshotsStillExplain`) preserve 404.
  - `WaterfallExplainTraceTest.java:115-209`: `CAPTURED` compressed `CalculationTrace` derives attributed steps for both flat-only (`lineIndex=0`) and mixed trailing flat (`lineIndex=1`) quotes with `outputSnapshot=null`, exact `BigDecimal` scale, zero cost keys, and 404 on out-of-range indices.
  - `DeterministicReplayGoldenMasterTest.java:74-110`: `ML-001-RAMP_FLAT_RAMP` verifies ramp lines `0` and `2` match `waterfall.steps` slices (`2` and `1` steps), interior flat line `1` returns derived attributed `LIST_PRICE`..`NET_PRICE` (`lineIndex=1`, `productExternalId="PRODUCT-1"`, `NET_PRICE.runningTotal == lineResults.get(1).getFinalPrice()`), and all 101 golden JSON outputs remain bit-identical.

### `GAP-02` (DRG-336 / Contract Hardening — Low / Non-Blocking) — **DEFERRED (`DEC-003`, `OQ-336-10`)**

- **Disposition (`DEC-003`):** Explicitly **DEFERRED outside Wave 02** to honor `story-drg-336-ramp-pricing-decision-brief.md` `OQ-336-10` NO-GO and confirmed-gaps-only discipline. Zero edits were made to `backend/services/quote-service/**`.
- **Exact Locations (For Future Non-Blocking Quote-Client Hardening Story):**
  - `backend/services/quote-service/src/main/java/com/opencrm/quote/client/PricingServiceClient.java:46` (`new ObjectMapper().findAndRegisterModules()` — Jackson default `FAIL_ON_UNKNOWN_PROPERTIES=true`)
  - `backend/services/quote-service/src/main/java/com/opencrm/quote/client/PricingExecuteView.java:19` (no `@JsonIgnoreProperties`)
  - `backend/services/quote-service/src/main/java/com/opencrm/quote/client/PricingLineResultView.java:19` (no `@JsonIgnoreProperties`; note `PricingLineResult.java:44` already has `contractedPrice` which is omitted only because `/execute` passes `Map.of()`)
  - `backend/services/quote-service/src/main/java/com/opencrm/quote/client/PricedPeriodView.java:22` (no `@JsonIgnoreProperties`; currently safe only because `PricedPeriod.java:28` marks `effectiveDate` `@JsonIgnore`)
  - Contrast with `backend/services/quote-service/src/main/java/com/opencrm/quote/client/PricingFinancialMetricsView.java:21` (explicitly annotated `@JsonIgnoreProperties(ignoreUnknown = true)` per ADR-006 additive contract tolerance).
- **Impact:** Zero runtime failure today on `/api/v1/pricing/execute`; tracked as a non-blocking follow-up once `OQ-336-10` clears or under a separate quote-client hardening story.

---

## 5. Known Gaps / Scope Disclosures (Gate 3 / `autojev-completion-review` Hygiene)

1. Only the targeted DRG-283 & DRG-336 backend unit and PostgreSQL Testcontainers integration suites listed in Section 1 were executed (512 tests total); full repository `scripts/ci/backend-unit.sh`, full `scripts/ci/frontend.sh`, and browser UAT scripts (`uat-cdk-ux.mjs`, `uat-crm-smoke.mjs`, `uat-full.mjs`, `chaos-crm.mjs`, `uat-jev-local.mjs`) were not run in Wave 01 `W01.2`.
2. DRG-337 (BC-03-12 usage-tier rating) is audited separately by `w03` in `docs/plans/drg-337-usage-tier-acceptance-verification.md` and is explicitly out of scope here (ADR-023 D-09).
3. GitNexus graph index is absent in this isolated worktree; verified read-only via source inspection and `rg` with zero edits to production code.
