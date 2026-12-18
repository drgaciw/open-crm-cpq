# Sprint 3 Loop 6 — Track C Fitness, Security, Flyway & GitNexus Verification (`W67.1`)

- **Rubric & Authorization:** `DEC-048` (`L6-R09`, `L6-R10`, `L6-R13`)
- **Evaluated Track C Base Commit:** `85ce1b7ec466951d10c04dffa4c89e3d711b1140` (`85ce1b7ec`)
- **Comparison Upstream (`origin/main` post-PRs `#1426` & `#1427`):** `880ff987d05fe57d3b3b81de45c23475348b150e` (`880ff987d`)
- **Diff Footprint (`origin/main..HEAD`):** `100` files across `4` backend services (`pricing-service`: `57`, `contract-asset-management`: `27`, `quote-service`: `11`, `pricebook-service`: `2`) and `docs/backlog/` (`3`)
- **Scope:** Strictly docs-only verification record (`0` production, test, SQL, YAML, or CI files modified by `W67.1`; `PricingRoleSecurityTest.java` untouched). `backend/contracts/`, `docs/architecture-audit/`, and `docs/ddd-audit/` do not exist on `880ff987d` (`contracts: []`).

---

## 1. Security & Event Contract Fitness (`L6-R09`)

Command executed on `85ce1b7ec` (JDK 25, Docker-free, Maven `-T 3`):

```bash
cd backend && ./mvnw -B -T 3 -Punit-tests -am \
  -pl libs/common,libs/security,services/pricing-service test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=EventContractFitnessTest,SecurityBaselineFitnessTest,PricingRoleSecurityTest
```

| Test Class | Module | Result | Time | Notes |
| --- | --- | --- | --- | --- |
| `EventContractFitnessTest` | `libs/common` | **6 / 0 / 0 / 0 PASS** | `0.139 s` | ADR-018 D5/D9 registry & single-emitter invariant |
| `SecurityBaselineFitnessTest` | `libs/security` | **18 / 0 / 0 / 0 PASS** | `0.663 s` | ADR-016 single baseline chain, `/internal/**` never open, outbound client auth |
| `PricingRoleSecurityTest` | `services/pricing-service` | **13 / 0 / 0 / 0 PASS** | `2.108 s` | Unmodified; auto-discovers all `/api/v1/**` routes via `everyRouteHasARule()` and `caseVariantsAreNotRouted()` |

### `pricing-service` Single-Chain Customizer Verification

- `PricingRoleSecurityTest` scans `com.opencrm.pricing` with `FilterType.REGEX, pattern = ".*SecurityConfiguration"` (`backend/services/pricing-service/src/test/java/com/opencrm/pricing/config/PricingRoleSecurityTest.java:125-126`), enforces case-sensitive MVC path matching in `caseVariantsAreNotRouted()` (`backend/services/pricing-service/src/test/java/com/opencrm/pricing/config/PricingRoleSecurityTest.java:288-301`), and enforces explicit route coverage across all discovered `@RestController` routes in `everyRouteHasARule()` (`backend/services/pricing-service/src/test/java/com/opencrm/pricing/config/PricingRoleSecurityTest.java:343-357`).
- All **17 / 17** `OpenCrmSecurityCustomizer` configuration classes in `pricing-service` match `.*SecurityConfiguration` on the single ADR-016 baseline chain (`0` extra `SecurityFilterChain` beans; `0` new security customizer classes added in `origin/main..HEAD`):
  1. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/allocation/DealAllocationSecurityConfiguration.java:13`
  2. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicySecurityConfiguration.java:33`
  3. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/arrbridge/ArrBridgeSecurityConfiguration.java:32`
  4. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/commitment/CommitmentSecurityConfiguration.java:16`
  5. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/config/PricingRoleSecurityConfiguration.java:41`
  6. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/contracted/ContractedPriceSecurityConfiguration.java:20`
  7. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/conversion/ConversionPricingSecurityConfiguration.java:33`
  8. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/cost/CostBasisSecurityConfiguration.java:24`
  9. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/decision/CommercialDecisionSecurityConfiguration.java:33`
  10. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/CalculationTraceSecurityConfiguration.java:20`
  11. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/maintenance/MaintenancePricingSecurityConfiguration.java:33`
  12. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/managed/ManagedPolicySecurityConfiguration.java:21`
  13. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/optimization/PriceOptimizationSecurityConfiguration.java:19`
  14. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ratetier/RateTierSecurityConfiguration.java:34`
  15. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/rebate/RebateSecurityConfiguration.java:24`
  16. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/releasecheck/ReleaseCheckSecurityConfiguration.java:16`
  17. `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ssp/SspSecurityConfiguration.java:16`

---

## 2. Standing-Hold, Hygiene & Collision Audit (`L6-R09`, `L6-R08`)

Diff audit over `git diff --name-only origin/main..HEAD` (`880ff987d..85ce1b7ec`, `100` files total):

| Held / Protected Target | Matched Files in `origin/main..HEAD` | Status |
| --- | --- | --- |
| `**/application*.yml` (all runtime flags & holds preserved) | `0` | **PASS** |
| `perpetual-maintenance.drl` | `0` | **PASS** |
| `MigrationCreditPolicy.java` | `0` | **PASS** |
| `PricingAuditLog.java` | `0` | **PASS** |
| `PricingRoleSecurityTest.java` | `0` | **PASS** |
| `DocumentApplyOrchestrator.java` | `0` | **PASS** |
| `QuoteDto.java` | `0` | **PASS** |
| `backend/libs/**` | `0` | **PASS** |
| `backend/services/gateway-service/**` | `0` | **PASS** |
| `.github/**` | `0` | **PASS** |
| `scripts/ci/**` | `0` | **PASS** |
| `docs/adr/**` | `0` | **PASS** |
| `frontend/proxy.conf.json`, `frontend/package*.json`, `frontend/**` (NgRx / FE) | `0` | **PASS** |
| Loop 5 commit `91f8840aa` overlap (`4` files) | `0` | **PASS** |
| Primary `integration` checkout WIP overlap (`58` dirty files) | `0` | **PASS** |
| `DRG-1029` dealer runtime code outside `docs/backlog/REQ-pricing-dealer-price-lists.md` | `0` | **PASS** |

- **Dealer Spec Guard (`L6-R08`):** `docs/backlog/REQ-pricing-dealer-price-lists.md:6` and `docs/backlog/REQ-pricing-dealer-price-lists.md:10` remain pre-build specification only, preserving all 5 unresolved forks (`D1`, `D3`, `D4`, `D5`, `AC-DL-4`) as `NEEDS_OWNER (drg only)` (`docs/backlog/REQ-pricing-dealer-price-lists.md:90-105`), with `0` runtime dealer-list files in `origin/main..HEAD`.
- **Production Source Hygiene (`src/main/java` in `origin/main..HEAD`):**
  - `KafkaTemplate`: **0** hits
  - `convertAndSend`: **0** hits
  - `"system"` actor fallback literal: **0** hits
  - `body(JsonNode.class)`: **0** hits

---

## 3. Flyway Ordering, Rollback & `.target(...)` Audit (`L6-R10`)

- **Flyway Order Check:**
  - Command: `bash scripts/ci/check-flyway-order.sh origin/main`
  - Result: **`Flyway order check OK against origin/main`** (exit `0`)
- **Migration Subdirectory Hygiene:** `SUBDIR_IN_MIGRATION = 0` across all `backend/services/*/src/main/resources/db/migration/` directories.
- **Repository-Wide Rollback `CASCADE` Audit:** `91 / 91` rollback scripts under `backend/services/*/src/main/resources/db/rollback/*.sql` contain **`0` executable `CASCADE` statements**.
- **Track C Flyway Migrations & Single-Transaction Guarded Rollbacks Added in `origin/main..HEAD`:**
  1. `backend/services/pricing-service/src/main/resources/db/migration/V27__rate_tier_rounding_policy_version.sql` + `backend/services/pricing-service/src/main/resources/db/rollback/R27__drop_rate_tier_rounding_policy_version.sql` (`BEGIN;`/`COMMIT;` single-transaction, `0` `CASCADE`, lossy rollback guard `SQLSTATE P0001`).
  2. `backend/services/contract-asset-management/src/main/resources/db/migration/V1_46__usage_rating_rounding_version_and_scale.sql` + `backend/services/contract-asset-management/src/main/resources/db/rollback/R1_46__drop_usage_rating_rounding_version_and_scale.sql` (`BEGIN;`/`COMMIT;` single-transaction, `0` `CASCADE`, lossy rollback guard `SQLSTATE P0001`).
- **`CODEOWNERS` Notice (`.github/CODEOWNERS:6`):** `**/db/migration/ @drgamtd0` applies to both `V27` (`pricing-service`) and `V1_46` (`contract-asset-management`); owner review by `@drgamtd0` is required on the Track C PR before merge.

### Migration Integration Test `.target(...)` Pin Verification

| Test Class | Pinned Target(s) | Exact Citation | Status |
| --- | --- | --- | --- |
| `ManagedPolicyMigrationIntegrationTest` | `.target("26")` | `backend/services/pricing-service/src/test/java/com/opencrm/pricing/managed/ManagedPolicyMigrationIntegrationTest.java:92` | **PASS** |
| `RateTierIntegrationTest` | `.target("20")` | `backend/services/pricing-service/src/test/java/com/opencrm/pricing/ratetier/RateTierIntegrationTest.java:266`, `backend/services/pricing-service/src/test/java/com/opencrm/pricing/ratetier/RateTierIntegrationTest.java:295` | **PASS** |
| `PricingContractedModesMigrationIntegrationTest` | `.target("23")` | `backend/services/pricing-service/src/test/java/com/opencrm/pricing/contracted/PricingContractedModesMigrationIntegrationTest.java:43`, `backend/services/pricing-service/src/test/java/com/opencrm/pricing/contracted/PricingContractedModesMigrationIntegrationTest.java:69` | **PASS** |
| `MigrationCreditConsumptionLedgerIntegrationTest` | `.target("23")` | `backend/services/pricing-service/src/test/java/com/opencrm/pricing/ramp/migration/MigrationCreditConsumptionLedgerIntegrationTest.java:52` | **PASS** |
| `RateTierRoundingV27MigrationIntegrationTest` | `.target("26")`, `.target("27")` | `backend/services/pricing-service/src/test/java/com/opencrm/pricing/ratetier/RateTierRoundingV27MigrationIntegrationTest.java:57`, `backend/services/pricing-service/src/test/java/com/opencrm/pricing/ratetier/RateTierRoundingV27MigrationIntegrationTest.java:74`, `backend/services/pricing-service/src/test/java/com/opencrm/pricing/ratetier/RateTierRoundingV27MigrationIntegrationTest.java:156`, `backend/services/pricing-service/src/test/java/com/opencrm/pricing/ratetier/RateTierRoundingV27MigrationIntegrationTest.java:169` | **PASS** |
| `UsageRatingRoundingV146MigrationIntegrationTest` | `.target("1.45")`, `.target("1.46")` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/persistence/UsageRatingRoundingV146MigrationIntegrationTest.java:59`, `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/persistence/UsageRatingRoundingV146MigrationIntegrationTest.java:78`, `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/persistence/UsageRatingRoundingV146MigrationIntegrationTest.java:155`, `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/persistence/UsageRatingRoundingV146MigrationIntegrationTest.java:168` | **PASS** |
| `TrueUpA4MigrationIntegrationTest` | `.target("1.45")` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/persistence/TrueUpA4MigrationIntegrationTest.java:55`, `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/persistence/TrueUpA4MigrationIntegrationTest.java:120` | **PASS** |
| `UsageRatingIntegrationTest` | `.target("1.31")` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/persistence/UsageRatingIntegrationTest.java:322`, `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/persistence/UsageRatingIntegrationTest.java:354` | **PASS** |
| `CapacityTrueUpScenario2IntegrationTest` | `.target("1.32")` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/persistence/CapacityTrueUpScenario2IntegrationTest.java:363`, `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/persistence/CapacityTrueUpScenario2IntegrationTest.java:404` | **PASS** |
| `AssetLifecycleScheduleIntegrationTest` | Latest schema version assertions updated to `"1.46"` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/asset/AssetLifecycleScheduleIntegrationTest.java:81`, `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/asset/AssetLifecycleScheduleIntegrationTest.java:99` | **PASS** |

---

## 4. GitNexus Change Analysis & Unwaived Risk Register (`L6-R13`)

### Fresh Index & Full Compare (`origin/main..HEAD`, `880ff987d..85ce1b7ec`)

- **Re-index command:** `node .gitnexus/run.cjs analyze --index-only --force`
  - Result: **`Repository indexed successfully (26.2s)`** — `94,902` nodes, `231,682` edges, `2,692` clusters, `1,122` flows. (Local LadybugDB FTS/BM25 extension unavailable; structural graph analysis complete.)
- **Full compare command:** `node .gitnexus/run.cjs detect-changes --scope compare --base-ref origin/main --repo .`
  - **Verbatim summary:**
    - `LISTING CAPPED: the changed-symbol list was capped, so it does not name every changed symbol. The counts and risk level still cover all of them.`
    - `Changes: 100 files, 1392 symbols`
    - `Affected processes: 30`
    - **`Risk level: critical`** (**UNWAIVED**)

### Slice Breakdown (`graph-slices.py`, Verified Sum `[100, 1392]`)

Because the full compare symbol listing capped, the Track C diff was decomposed into disjoint service slices via the read-only temporary-index slice helper:

| Slice | Files | Symbols | Affected Processes | Risk Level | Status |
| --- | ---: | ---: | ---: | --- | --- |
| `pricing-service` | `57` | `892` | `22` | **`critical`** | **UNWAIVED — see verification below** |
| `contract-asset-management` | `27` | `255` | `8` | **`high`** | **UNWAIVED — see verification below** |
| `quote-service` | `11` | `215` | `0` | `low` | Covered by quote renewal unit suite |
| `pricebook-service` | `2` | `8` | `0` | `low` | Covered by `PriceBookInternalResolutionServiceTest` |
| `other` (`docs/backlog/`) | `3` | `22` | `0` | `low` | Docs-only backlog refresh (`L6-R08`, `L6-R06`, `L6-R07`) |
| **Verified Total** | **`100`** | **`1,392`** | **`30`** | **`critical`** | Matches full compare `[100, 1392]` exactly |

### Unwaived `CRITICAL` and `HIGH` Risks with Concise Verification Evidence

Neither `CRITICAL` nor `HIGH` risk is waived. Every elevated-risk execution flow was re-verified directly on `85ce1b7ec` (JDK 25, Maven `-T 3`, Docker-free):

1. **`CRITICAL` — `pricing-service` (`57` files, `892` symbols, `22` affected execution flows):**
   - **Affected flow groups:**
     - `ReplayWithMode` (`IsCostOrMarginReason`, `CalculationTraceCodec`, `ExactTreeReader`, `Gunzip`; 8-step and 6-step replay & cost-redaction flows)
     - `Resolve` (`GetMetricCode`, `GetProductExternalId`, `GetTenantId`, `GetTiers`; `RateTierService` `v1`/`v2` rounding DTO mapping)
     - `Evaluate` (`Credits`, `CreditRef`, plus `12` additional settlement/credit/pricing execution flows across `ConversionPricingService`, `MaintenancePricingService`, and `PricingExecutionService`)
   - **Concise verification evidence on `85ce1b7ec` (`58 / 58` targeted unit & security tests PASS + `13 / 13` unmodified `PricingRoleSecurityTest`):**
     - `PricingA6A8A10AcceptanceTest` (`12/12`), `PriceComparisonAndReplaySecurityTest` (`1/1`) — verifies role-filtered cost redaction, separate comparison revision, and all 3 replay modes without leaking cost/margin reasons.
     - `RateTierDeterminismAndParityTest` (`7/7`), `RateTierSecurityTest` (`5/5`) — verifies `v1`/`v2` rounding parity (`$0.005+$0.005=$0.02`, `JPY 3023`, `KWD 12.346`), unsupported-combo refusal, and RS256 RBAC/tenant isolation.
     - `ConversionPricingSecurityTest` (`4/4`), `PricingA9SettlementAcceptanceTest` (`3/3`), `HybridMigrationLedgerExecutionRegressionTest` (`10/10`) — verifies A9 maintenance proration, conversion reconciliation, and single-consumption V23 credit ledger enforcement.
     - `RenewalL6R03ExtensionsTest` (`16/16`) — verifies single renewal resolver precedence, held protections, and undated fail-closed guards.
   - **Remaining CI gate:** Docker PG16 migration & ledger ITs (`RateTierRoundingV27MigrationIntegrationTest`, `MigrationCreditConsumptionLedgerIntegrationTest`, `ManagedPolicyMigrationIntegrationTest`, `RateTierIntegrationTest`, `PricingContractedModesMigrationIntegrationTest`) require GitHub Actions Docker CI (`L6-R12`).

2. **`HIGH` — `contract-asset-management` (`27` files, `255` symbols, `8` affected execution flows):**
   - **Affected flow groups:**
     - `CreateRenewalOpportunity` (`4` flows: `RenewalOpportunityDto`, `FindByTenantIdAndContractIdAndCurrentEndDateAndStatus`, `ExistsOpenDocument`, `FindByIdAndTenantIdForUpdate`)
     - `RatePeriod` (`4` flows: `Schedule`, `SubscriptionId`, `MetricCode`, `BusinessException`)
   - **Concise verification evidence on `85ce1b7ec` (`51 / 51` targeted unit tests PASS):**
     - `RenewalOpportunityServiceTest` (`8/8`), `PricingRenewalResolveClientTest` (`11/11`), `RenewalUpliftCalculatorTest` (`15/15`) — verifies ADR-016 `OutboundAuth` wiring to `POST /internal/v1/pricing/renewals/resolve`, real exit-period commercial evidence, `V1_29` fail-closed guards, and malformed-marker/undated fail-closed refusal.
     - `UsageRatingPersistenceServiceTest` (`8/8`), `UsagePeriodRateCalculatorTest` (`9/9`) — verifies `v1`/`v2` usage-tier rounding parity with `pricing-service` and single-outbox persistence semantics.
   - **Remaining CI gate:** Docker PG16 ITs (`UsageRatingRoundingV146MigrationIntegrationTest`, `RenewalOpportunityIntegrationTest`, `AssetLifecycleScheduleIntegrationTest`, `TrueUpA4MigrationIntegrationTest`) require GitHub Actions Docker CI (`L6-R12`).

---

## 5. Honest Known Gaps & Release Gates (`L6-R11`, `L6-R12`, `L6-R14`)

1. **Docker PostgreSQL 16 `*IntegrationTest` Gate (`L6-R12` / `OPS-001`):** Local verification is strictly Docker-free; none of the `*IntegrationTest` classes (including `V27` and `V1_46` rollback/re-migrate ITs) executed against live PostgreSQL 16 locally. Real GitHub Actions Docker PG16 `conclusion: success` on the exact Track C PR head SHA is mandatory before claiming integration green or Ready for Review.
2. **Full Reactor & Unified Acceptance Suite (`L6-R11` / `W67.2`):** Full `scripts/ci/backend-unit.sh` (`19/19`) and the unified Dec 11 trace-matrix acceptance test (`PricingLoop6Dec11AcceptanceTest`) are owned and executed separately by `W67.2` (`w04`).
3. **Owner Review & Stop Gates (`L6-R14` / `CODEOWNERS`):** Both `V27` and `V1_46` match `.github/CODEOWNERS:6` (`**/db/migration/ @drgamtd0`), and Loop 6 closure requires explicit owner (`drg`) approval before marking PR Ready for Review, merging, or advancing to Loop 7.
