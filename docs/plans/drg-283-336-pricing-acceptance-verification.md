# DRG-283 & DRG-336 Pricing Acceptance Verification Report

- **Run ID:** `20261207-123040` (Wave 01, Task `W01.2`, Worker `w02`)
- **Verified Git SHA:** `08f9ba6f1d59a9ba87df8069e8e3e8ec4ebe1fba` (`origin/main`, branch `factory/20261207-123040/w02`)
- **Verification Date:** `2026-12-07`
- **Verification Mode:** Read-only code audit + live Maven unit & PostgreSQL Testcontainers integration execution (zero edits to `backend/**` or `frontend/**`)
- **Governance Frame:** `DEC-001` (Gate 0, Gate 2 G2.1/G2.2/G2.4, Gate 3) & `DEC-002` (`OD-03c`), `ADR-023` (Accepted), `REQ-price-ramping.md`, `story-drg-336-ramp-pricing-decision-brief.md`, `delegated-drg-311-decisions-2026-12-05.md`, `delegated-drg-449-decisions-2026-12-05.md`
- **Host Environment:** Temurin Java 25 (`/home/nimo/.local/share/jdks/temurin-25`), Docker `29.9.3` (Testcontainers PostgreSQL `postgres:16-alpine`). Shared Maven libraries pre-installed in `~/.m2` (`mvnw install` skipped per orchestrator ruling).
- **GitNexus Disclosure:** `.gitnexus/` is not present inside isolated worktree `/home/nimo/worktrees/factory-live/open-crm-cpq/20261207-123040/w02`; no production code symbol was modified. All symbol references, call paths, and config holds were verified directly via source reads and `rg`.

---

## Executive Verdict

| Scope | Executable Evidence | Code Audit Verdict | Sign-Off / Governance Status |
|---|---|---|---|
| **DRG-283** (Pricing Epic: deterministic replay, identical `PriceElement`s, per-line traces) | **369/369** `pricing-service` tests PASS (363 unit + 6 PostgreSQL IT) + **11/11** `EvidenceChain*` unit tests PASS | **Substantially Proven with 1 Confirmed Gap (`GAP-01`) & 2 Documented Architectural Boundaries** | Bit-exact replay (101 golden scenarios + 107 DRG-311 trace/replay unit tests + 5 PostgreSQL ITs) and DRG-432 `WaterfallExecutor`/`PriceElement` (29 tests) pass. See `GAP-01` below for flat-line `/execute` `explainLine` 404/empty behavior and documented DRG-432/DRG-311 boundaries. |
| **DRG-336** (BC-03-09: Ramp pricing per term period through quote flow) | **143/143** `quote-service` tests PASS (118 unit + 25 PostgreSQL IT) + **37/37** ramp/governance + **55/55** AC-07/D-03/DRL unit tests PASS | **R1 Functional Criteria Proven; Zero Blocking Functional Defects; 1 Non-Blocking Hardening Observation (`GAP-02`)** | All R1 acceptance scenarios (`AC-01`..`AC-04`, `AC-07`..`AC-09`), `RampPricingStartup` coupling guard, quote-to-pricing-to-`QuoteAccepted` snapshot flow, and all standing holds (`opencrm.pricing.ramp.enabled=false`, `acv-version=legacy`, `margin.source=placeholder`) are verified intact. Formal Linear Done and enablement remain gated on `OQ-336-1..12`, `DRG-614`, and `DRG-339`. |

**Grand Total Tests Executed:** **512 / 512 PASS** (481 unit + 31 PostgreSQL Testcontainers integration; 0 failures, 0 errors, 0 skipped).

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
| **Every priced line carries calculation trace / waterfall attribution** | **PARTIAL — See `GAP-01`** | **Ramp lines (`/execute`):** `RampPeriodPricer.java:149-160` (per-period `waterfall`) + `PricingExecutionService.java:650-673` (`lineIndex` + `productExternalId` on `PERIOD_SELECTION` & migration credit steps). **All lines (`PriceLines`):** `PriceLinesTransaction.java:121-123` + `LineWaterfall.java:21-72` (derives attributed flat steps & extracts ramp steps). **Flat lines (`/execute`):** `PricingExecutionService.java:652` skips flat lines; `WaterfallExplainService.java:85-103` returns 404 or empty `[]`. | `PricingWaterfallStepsTest` (4/4 PASS); `DeterministicReplayGoldenMasterTest` (lines 73-90, PASS); `WaterfallExplainServiceTest` (13/13 PASS) | Quote-level `CalculationTrace` captures `lineResults[i]` for every line and `POST /api/v1/pricing/lines` returns per-line waterfalls for both flat and ramp lines. However, on `POST /api/v1/pricing/execute` (the endpoint `QuoteService.calculate` calls), `GET /api/v1/pricing/waterfall/{quoteExternalId}/lines/{lineIndex}` fails with **404** for every flat-only quote and every trailing flat line, and returns **`[]`** for interior flat lines (`GAP-01`). |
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

## 4. Confirmed Gaps

### `GAP-01` (DRG-283 — Medium / Functional Scope Gap): Flat-Line Waterfall Attribution Missing on `/api/v1/pricing/execute` + `explainLine`

- **Exact Locations:**
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/PricingExecutionService.java:639-701` (`buildWaterfall`, specifically line `652`: `if (line.getPricedPeriods() == null) { continue; }`)
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/WaterfallExplainService.java:85-103` (`explainLine`)
  - `backend/services/pricing-service/src/main/java/com/opencrm/pricing/lines/LineWaterfall.java:13-57` (derives flat-line steps only for `POST /api/v1/pricing/lines`, not for `/execute` or `explainLine`)
  - `backend/services/pricing-service/src/test/java/com/opencrm/pricing/execution/DeterministicReplayGoldenMasterTest.java:84-89` (explicitly pins interior flat line `explainLine(..., 1)` to empty `[]`)
- **Reproducible Root Cause:**
  - `QuoteService.calculate` calls `POST /api/v1/pricing/execute`, which runs `PricingExecutionService.buildWaterfall`. That method only populates `lineIndex` and `productExternalId` on `PERIOD_SELECTION` (and hybrid migration credit) steps for ramp-scheduled lines; flat lines produce zero line-attributed steps in `PricingWaterfall.steps` (only 3 quote-level aggregate steps `LIST_PRICE`, `BASE_PRICE`, `NET_PRICE` with `lineIndex = null`).
  - `WaterfallExplainService.explainLine(quoteExternalId, auditId, lineIndex)` filters `waterfall.getSteps()` by `step.getLineIndex() == lineIndex` and checks `lineKnown = steps.stream().anyMatch(s -> s.getLineIndex() >= lineIndex)`.
  - As a result:
    1. For **every flat-only quote** (all live quotes while `opencrm.pricing.ramp.enabled=false`), `GET /api/v1/pricing/waterfall/{quoteExternalId}/lines/0` returns **404 Not Found**.
    2. For a **mixed quote with a trailing flat line** (e.g., line 0 ramp, line 1 flat), `GET /api/v1/pricing/waterfall/{quoteExternalId}/lines/1` returns **404 Not Found**.
    3. For a **mixed quote with an interior flat line** (`ML-001-RAMP_FLAT_RAMP`, line 0 ramp, line 1 flat, line 2 ramp), `GET /api/v1/pricing/waterfall/{quoteExternalId}/lines/1` returns **200 with `steps: []`**.
  - Meanwhile, `PricingAuditLog.calculation_trace` (and `output_snapshot`) already persists `PricingResult.lineResults` for every line, and `LineWaterfall.steps(lineIndex, lineResult, quoteSteps)` already exists in `pricing-service` for `PriceLines` (`POST /api/v1/pricing/lines`).
- **Proposed Wave 02 Minimal Fix & Regression Test (Requires `arch`/`dec` Approval Before Editing):**
  - **Fix scope:** Keep `PricingExecutionService.buildWaterfall` unchanged (preserving `execute/01..04` golden fixtures and `PricingWaterfallStepsTest`). Promote `LineWaterfall` to a shared package-accessible helper (e.g., `com.opencrm.pricing.waterfall.LineWaterfall` or public in `com.opencrm.pricing.lines`) and update `WaterfallExplainService.explainLine` so that when the audit row has a decoded `PricingResult` (from `CalculationTrace` or `outputSnapshot`) with `0 <= lineIndex < lineResults.size()` and no `lineIndex`-attributed steps exist in `waterfall.steps`, it derives that flat line's attributed steps (`LIST_PRICE`, optional `BASE_PRICE`/`DISCOUNT`/`SURCHARGE`/rule adjustment, `NET_PRICE`) from the recorded `PricingLineResult` via `LineWaterfall.steps(lineIndex, lineResult, waterfall.getSteps())` — still returning 404 for `lineIndex < 0` or `lineIndex >= lineResults.size()` and for legacy rows lacking `lineResults`.
  - **Regression tests:** Add unit tests in `WaterfallExplainServiceTest` / `WaterfallExplainTraceTest` covering (1) single flat line via `/execute` → `explainLine(..., 0)` returns attributed steps instead of 404, (2) mixed quote with trailing flat line → `explainLine(..., 1)` returns attributed flat steps instead of 404, (3) out-of-range line index still returns 404, and update `DeterministicReplayGoldenMasterTest.java:86` (currently asserting empty steps for flat line 1) if `dec`/`arch` approves changing that contract.

### `GAP-02` (DRG-336 / Contract Hardening — Low / Non-Blocking): Missing `@JsonIgnoreProperties(ignoreUnknown = true)` on Quote Pricing Response Views

- **Exact Locations:**
  - `backend/services/quote-service/src/main/java/com/opencrm/quote/client/PricingServiceClient.java:46` (`new ObjectMapper().findAndRegisterModules()` — Jackson default `FAIL_ON_UNKNOWN_PROPERTIES=true`)
  - `backend/services/quote-service/src/main/java/com/opencrm/quote/client/PricingExecuteView.java:19` (no `@JsonIgnoreProperties`)
  - `backend/services/quote-service/src/main/java/com/opencrm/quote/client/PricingLineResultView.java:19` (no `@JsonIgnoreProperties`; note `PricingLineResult.java:44` already has `contractedPrice` which is omitted only because `/execute` passes `Map.of()`)
  - `backend/services/quote-service/src/main/java/com/opencrm/quote/client/PricedPeriodView.java:22` (no `@JsonIgnoreProperties`; currently safe only because `PricedPeriod.java:28` marks `effectiveDate` `@JsonIgnore`)
  - Contrast with `backend/services/quote-service/src/main/java/com/opencrm/quote/client/PricingFinancialMetricsView.java:21` (explicitly annotated `@JsonIgnoreProperties(ignoreUnknown = true)` per ADR-006 additive contract tolerance).
- **Impact:** Zero runtime failure today on `/api/v1/pricing/execute`, so **not** a DRG-336 acceptance blocker. However, any future additive field on `PricingResult`, `PricingLineResult`, or `PricedPeriod` will break every `QuoteService.calculate` call unless `@JsonIgnoreProperties(ignoreUnknown = true)` is added to these three view DTOs (or configured on `PricingServiceClient`'s `ObjectMapper`).
- **Proposed Wave 02 Minimal Fix (Optional / Hardening Only, Respecting `OQ-336-10`):** Add `@JsonIgnoreProperties(ignoreUnknown = true)` to `PricingExecuteView`, `PricingLineResultView`, and `PricedPeriodView` + a deserialization tolerance unit test in `quote-service`, only if authorized outside DRG-336 `OQ-336-10` NO-GO.

---

## 5. Known Gaps / Scope Disclosures (Gate 3 / `autojev-completion-review` Hygiene)

1. Only the targeted DRG-283 & DRG-336 backend unit and PostgreSQL Testcontainers integration suites listed in Section 1 were executed (512 tests total); full repository `scripts/ci/backend-unit.sh`, full `scripts/ci/frontend.sh`, and browser UAT scripts (`uat-cdk-ux.mjs`, `uat-crm-smoke.mjs`, `uat-full.mjs`, `chaos-crm.mjs`, `uat-jev-local.mjs`) were not run in Wave 01 `W01.2`.
2. DRG-337 (BC-03-12 usage-tier rating) is audited separately by `w03` in `docs/plans/drg-337-usage-tier-acceptance-verification.md` and is explicitly out of scope here (ADR-023 D-09).
3. GitNexus graph index is absent in this isolated worktree; verified read-only via source inspection and `rg` with zero edits to production code.
