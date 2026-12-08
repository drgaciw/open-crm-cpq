# Wave 09 Acceptance Verification Audit Report (`DRG-557`, `DRG-470`, `DRG-471`, `DRG-569`, `W09.3`)

- **Audit Task:** Wave 10 `W10.3` (Read-Only Wave 09 Acceptance Verification Audit)
- **Governance Anchor:** Owner `drg` verbatim sign-off (`2026-12-07 23:00 UTC` / `18:00 EST`) and `DEC-013` (Waves 08–10 Pre-Calibration & DoD Rubric)
- **Verified Base SHA:** `44ae1462d100cc8688b1573059279745152493ae` (`44ae1462` — `factory(wave-09): merge w03 - Wave 08 acceptance verification audit report`)
- **Audited Diff Range:** `0d461052..44ae1462` (strictly **43 Added (`A`) files**: 22 `W09.1`, 20 `W09.2`, 1 `W09.3`; **0** modified/deleted files)
- **Audit Scope:** Strictly docs-only report grounded on `44ae1462`. Zero edits to `backend/**`, `frontend/**`, `docs/adr/**`, `docs/backlog/**`, `docs/renewals-amendments/**`, or existing `docs/plans/**`.
- **Overall Verdict on `44ae1462`:** **PASS — ALL WAVE 09 DELIVERABLES, LOCKED INTERFACES & UNSIGNED-OFF STANDING HOLDS VERIFIED** (Wave 10 items honestly marked **IN-FLIGHT IN WAVE 10** in §6).

---

## 1. Base-SHA Honesty & Wave 09–10 Rollup (`44ae1462`)

| Deliverable | Scope | Status on `44ae1462` | Verified Grounding |
|---|---|---|---|
| **`W09.1` (`DRG-557` + `DRG-470`)** | CAM `V1_30` + manual rollback + `com.opencrm.contract.usage.ingestion/**` + fail-closed `Admin`+`tid` API + `UsageIngestionEventPort` seam | **LANDED & VERIFIED** | Merge `fd68a0bd` (`8332beaf`): 22 added files (1,933 lines); `scripts/ci/check-flyway-order.sh` PASS; 12 `@Test` methods; Wave 09 gate verified 743/743 CAM unit + 2/2 Postgres 16 IT PASS. |
| **`W09.2` (`DRG-471` + `DRG-569`)** | CAM pure deterministic `com.opencrm.contract.usage.rating/**` (`UsagePeriodRateCalculator`, `CapacityTrueUpPolicyCalculator`) | **LANDED & VERIFIED** | Merge `e4e3c062` (`95850158`): 20 added files (1,446 lines); 100% verbatim match on all locked public types/methods; 14 `@Test` methods; Wave 09 gate verified 14/14 calculator + 747/747 CAM unit PASS. |
| **`W09.3` (Wave 08 Verification Report)** | `docs/plans/wave-08-drg337-drg582-drg625-adr041-verification.md` | **LANDED & VERIFIED** | Merge `44ae1462` (`e47ecf2a`): 1 added file (`:1-122`), verifying all 45 Wave 08 files on `0d461052`. |
| **`W10.1` (`libs/common` + CAM Persistence/Audit/Outbox)** | Promote `USAGE_INGESTED_V1`/`USAGE_RATED_V1` `RESERVED -> PUBLISHED` (+ `published-schemas.txt`), wire `com.opencrm:audit` + `V1_31` (`rated_usage_periods`, `capacity_trueup_assessments`, `audit_entries` + append-only triggers) + single outbox emitters + `usage/persistence/**` | **IN-FLIGHT IN WAVE 10** | Owned by `w01` — **not present on `44ae1462`**; verified pre-state in §4; zero Wave 10 citations fabricated. |
| **`W10.2` (`REQ` Alignment + Parity Suite)** | Align `docs/backlog/REQ-usage-tier-rating.md` interval notation to `[0, U_1]` / `(L_k, U_k]` + add `RateTierDeterminismAndParityTest` in `pricing-service` | **IN-FLIGHT IN WAVE 10** | Owned by `w02` — **not present on `44ae1462`**; zero Wave 10 citations fabricated. |

---

## 2. `W09.1` — `DRG-557` + `DRG-470` (CAM `V1_30` & `com.opencrm.contract.usage.ingestion/**`)

### 2.1 Flyway `V1_30` & Manual Rollback

| Requirement (`DEC-013` §3 & Wave 09 `W09.1`) | Status | Verified Evidence (`44ae1462`) |
|---|---|---|
| `V1_30__create_usage_meter_tables.sql` avoids hardcoded `SET search_path` and creates `meter_definitions` + `usage_records` with all constraints & indexes | **PASS** | `backend/services/contract-asset-management/src/main/resources/db/migration/V1_30__create_usage_meter_tables.sql:2` (no `SET search_path`), `:4-35` (`meter_definitions`: `uq_meter_definitions_tenant_metric` `:20-21`, `metric_category IN ('CORE', 'PVU', 'TB', 'SESSION', 'API_CALL', 'OTHER')` `:22-23`, `late_arrival_grace_hours >= 0` `:30-31`), `:37-81` (`usage_records`: `uq_usage_records_tenant_idempotency` `:57-58`, `fk_usage_records_meter` `:59-60`, `quantity >= 0` `:61-62`, `window_end > window_start` `:63-64`, `payload_digest ~ '^[0-9a-f]{64}$'` `:65-66`, composite lookup index `idx_usage_records_period_lookup` `:77-78`). |
| Manual rollback drops child then parent without `CASCADE` and removes `version = '1.30'` history row | **PASS** | `backend/services/contract-asset-management/src/main/resources/db/rollback/V1_30__drop_usage_meter_tables.sql:3-14` (`BEGIN;` `:3`, drops `usage_records` `:7` then `meter_definitions` `:10` with zero `CASCADE`, `DELETE FROM flyway_schema_history WHERE version = '1.30'` `:12`, `COMMIT;` `:14`). Verified via `bash scripts/ci/check-flyway-order.sh` (`Flyway order check OK against origin/main`). |

### 2.2 Locked Wave 09 -> Wave 10 Repository & Event Port Seam

| Locked Contract (`waves/wave-09/plan.md:31-42`) | Status | Verified Evidence (`44ae1462`) |
|---|---|---|
| `MeterDefinitionRepository` (`findByTenantIdAndMetricCode`, `findByTenantIdOrderByMetricCodeAsc`) | **PASS** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/ingestion/MeterDefinitionRepository.java:13,15`. |
| `UsageRecordRepository` (exact 3 locked query methods + period overlap query) | **PASS** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/ingestion/UsageRecordRepository.java:14` (`findByTenantIdAndIdempotencyKey`), `:16-21` (`findByTenantIdAndSubscriptionIdAndMetricCodeAndWindowEndGreaterThanAndWindowStartLessThanOrderByWindowStartAscIdAsc`), `:23-25` (`findByTenantIdAndSubscriptionIdOrderByWindowStartAscIdAsc`). |
| `UsageIngestionEventPort` + `@ConditionalOnMissingBean` `LoggingUsageIngestionEventPort` with **ZERO** premature `OutboxEventPublisher.publish` calls while `USAGE_INGESTED_V1` is `RESERVED` | **PASS** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/ingestion/UsageIngestionEventPort.java:12-14`; `LoggingUsageIngestionEventPort.java:11-18`; `UsageIngestionConfiguration.java:11-18` (`@ConditionalOnMissingBean(UsageIngestionEventPort.class)`). Confirmed 0 `OutboxEventPublisher` references across all 20 Java files in `usage/ingestion/**`. |

### 2.3 Idempotency, Digest, Late-Arrival Window, Fail-Closed API & Tests

| Requirement | Status | Verified Evidence (`44ae1462`) |
|---|---|---|
| Entities & canonical 64-hex SHA-256 `UsagePayloadDigest` | **PASS** | `MeterCategory.java:6-13`; `MeterDefinition.java:21-74`; `UsageRecord.java:21-84` (`updatable = false`); `UsagePayloadDigest.java:22-64` (scale-4 `HALF_UP` quantity `:38`, `MICROS` truncation `:39-40`, SHA-256 64-hex `:54-56`). |
| Idempotent replay (`200 replayed=true`, zero duplicate rows/events), mismatch `409 IDEMPOTENCY_CONFLICT`, late-arrival preservation, validation, event emitted only when `created == true` | **PASS** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/ingestion/UsageIngestionService.java:77-123` (`createMeter` `409 METER_CODE_EXISTS`), `:137-243` (`ingest`: validation `:138-154`, replay `:164-171`, conflict `:173`, active meter check `:176-181`, late-arrival preserving true `windowStart`/`windowEnd` `:188-205`, `eventPort.publishIngested` populating all 14 `UsageIngestedEvent` fields strictly on create `:223-242`), `:246-282` (`listUsageRecords`). |
| Fail-closed DTO-only REST API & `Admin`+JWT `tid` (`403 TENANT_REQUIRED`) RBAC (`ADR-006`, `ADR-016`) | **PASS** | `UsageIngestionController.java:43-87` (`POST`/`GET /api/v1/contracts/meters`, `POST`/`GET /api/v1/contracts/usage-records`, `201`/`200` `:72`), `:92-117` (`requireCaller` UUID `tid` -> `403 TENANT_REQUIRED`); `UsageIngestionSecurityConfiguration.java:15-27` (`Admin` via `EntraRoleAuthorities`); DTOs `CreateMeterDefinitionRequest.java:13-21`, `MeterDefinitionDto.java:9-21`, `IngestUsageRequest.java:15-27`, `UsageRecordDto.java:10-27`, `IngestUsageOutcome.java:7-8` (zero request `tenantId`). |
| Unit, security & PostgreSQL 16 Testcontainers IT coverage (12 `@Test`) | **PASS** | `UsageIngestionServiceTest.java:67-282` (`6` `@Test`: digest determinism, ingest+replay, `409 IDEMPOTENCY_CONFLICT`, late-arrival preservation, validation/duplicate meter, conditional port seam); `UsageIngestionSecurityTest.java:175-268` (`4` `@Test`: `401`, non-`Admin` `403`, bad/missing `tid` `403 TENANT_REQUIRED`, cross-tenant isolation); `UsageIngestionIntegrationTest.java:101-279` (`2` `@Test`: full Postgres 16 lifecycle with `outbox_events == 0` `:168-180` + `V1_30` migrate/rollback/re-migrate `:222-279`). |

---

## 3. `W09.2` — `DRG-471` + `DRG-569` (Pure Calculators in `com.opencrm.contract.usage.rating/**`)

### 3.1 Exact Locked Public API Verification (`waves/wave-09/plan.md:43-62`)

- **All 9 `DRG-471` files verified exact match:** `UsageTierModel.java:4-8`, `PinnedRateTier.java:6-12`, `PinnedRateSchedule.java:6-13`, `UsageObservation.java:8-14`, `UsageRatingInput.java:8-18`, `RatedTierSlice.java:6-14`, `UsageRatingResult.java:7-19`, `UsageRatingException.java:7-37` (`PERIOD_FROZEN` HTTP `409` `:19-21`), `UsagePeriodRateCalculator.java:37,63-286`.
- **All 9 `DRG-569` files verified exact match:** `TrueUpPolicyScope.java:7-13`, `MeasurementAggregation.java:4-8`, `BackdatingRule.java:4-8`, `TrueDownRule.java:4-8`, `TrueUpOutcome.java:4-9`, `TrueUpPolicyRule.java:8-44` (`.defaults(...)` `DEFAULT`/`PEAK`/`9`/`0.0000`/`1.0000`/`NONE`/`NEVER` `:29-44`), `CapacityTrueUpInput.java:9-20`, `CapacityTrueUpResult.java:7-25`, `CapacityTrueUpPolicyCalculator.java:31,58-170`.
- **Dependency Purity:** 17/18 production files import strictly `java.*` only; `UsageRatingException.java:3-4` imports `BusinessException` + `HttpStatus`. Zero Spring Web/JPA/DI annotations, zero Flyway, zero `pom.xml` or `application.yml` edits.

### 3.2 `UsagePeriodRateCalculator` (`DRG-471`) & `CapacityTrueUpPolicyCalculator` (`DRG-569`) Verification

| Requirement (`DEC-013` §3 & Wave 09 `W09.2`) | Status | Verified Evidence (`44ae1462`) |
|---|---|---|
| Exact `DRG-337` bracket & rounding parity (`[0, U_1]` / `(L_k, U_k]`, `HALF_UP` scale 4/2, `GRADUATED`/`VOLUME`/`STAIRSTEP`) | **PASS** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/UsagePeriodRateCalculator.java:39-42` (scales 4/2 `HALF_UP`), `:63-129` (contiguous validation starting at `0`), `:193-199` (bounded top-tier cap), `:206-265` (`GRADUATED`/`VOLUME`/`STAIRSTEP`), `:303-316` (`findMatchingBracket` exact match to `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ratetier/RateTierEvaluator.java:315-328`), `:318-323` (`computeEffectiveUnitRate`). |
| Frozen-period refusal (`409 PERIOD_FROZEN`), UTC overlap window, `excludedLateCount`, and order-independent 64-hex SHA-256 `traceDigest` | **PASS** | `UsagePeriodRateCalculator.java:138-142` (`periodFrozen` -> `409 PERIOD_FROZEN`), `:163-180` (UTC `[billingPeriodStart 00:00Z, billingPeriodEnd+1d 00:00Z)` overlap & `excludedLateCount`), `:48-53,185` (`CANONICAL_OBSERVATION_ORDER` sort by `usageRecordId`), `:270-272,325-398` (64-hex SHA-256 `traceDigest`). |
| 5-rung true-up precedence (`CLAUSE -> LINE -> AGREEMENT -> ACCOUNT -> DEFAULT`), `PEAK`/`AVERAGE`/`SUM`, 9-month rolling window | **PASS** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/usage/rating/CapacityTrueUpPolicyCalculator.java:42-45,58-75` (`POLICY_PRECEDENCE` & `resolveWinningPolicy`), `:101-117,172-202` (rolling `[assessmentDate.minusMonths(windowMonths), assessmentDate]` + `PEAK`/`AVERAGE`/`SUM` scale 4 `HALF_UP`). |
| `FROZEN_SKIPPED`, tolerance band, exact `BigDecimal` ceiling pack rounding, `trueDown = NEVER` (zero negative credits), order-independent SHA-256 `traceDigest` | **PASS** | `CapacityTrueUpPolicyCalculator.java:98-99` (`toleranceThreshold`), `:124-128` (`snapshotFrozen` -> `FROZEN_SKIPPED` / `0.00`), `:129-133` (`NO_EXCEEDANCE` / `0.00` / `TrueDownRule.NEVER`), `:134-138` (`WITHIN_TOLERANCE` / `0.00`), `:139-145` (`TRUE_UP_REQUIRED`: `rawExceedance.divide(packSize, 0, RoundingMode.CEILING)` `:142`, `roundedOverageUnits` `:143`, `trueUpAmount` scale 2 `HALF_UP` `:144`), `:47-52,115,147-150,246-298` (order-independent 64-hex SHA-256 `traceDigest`). |
| Comprehensive Unit & Deterministic Replay Coverage (14 `@Test`) | **PASS** | `UsagePeriodRateCalculatorTest.java:27-205` (`7` `@Test`: `GRADUATED`/`VOLUME`/`STAIRSTEP` worked examples & boundaries, `409 PERIOD_FROZEN`, UTC window & late-arrival toggle, permutation-invariant `traceDigest`, invalid/overflow rejection); `CapacityTrueUpPolicyCalculatorTest.java:25-195` (`7` `@Test`: defaults, 5-rung precedence, 9-month rolling `PEAK`/`AVERAGE`/`SUM`, tolerance + ceiling pack rounding + `trueDown = NEVER`, `FROZEN_SKIPPED`, order-independent `traceDigest`, validation). |

---

## 4. `W09.3` Deliverable & Wave 10 Pre-State Honesty (`44ae1462`)

- **`W09.3` Landed Report:** `docs/plans/wave-08-drg337-drg582-drg625-adr041-verification.md:1-122` verified present on `44ae1462` (`Base SHA 0d461052`, `PASS` verdict `:8`, 3 non-blocking observations `:108-115`).
- **Wave 10 Pre-State Confirmed Clean on `44ae1462` (Zero Premature Leakage):**
  - `backend/libs/common/src/main/java/com/opencrm/common/event/EventContractRegistry.java:561-562,569-570,643-644,660-662`: `USAGE_INGESTED_V1` & `USAGE_RATED_V1` remain `Status.RESERVED`.
  - `backend/libs/common/src/test/resources/event-contracts/published-schemas.txt:1-719`: 0 `UsageIngested`/`UsageRated` entries; 0 diff in `0d461052..44ae1462`.
  - `backend/services/contract-asset-management/pom.xml:1-152`: 0 `com.opencrm:audit` dependency yet; 0 diff in `0d461052..44ae1462`.
  - `V1_31`, `com.opencrm.contract.usage.persistence/**`, and `RateTierDeterminismAndParityTest.java` do not yet exist on `44ae1462`.
  - `git diff 0d461052..44ae1462 --name-status` is strictly **43 Added (`A`)** files (0 modified existing files; 0 edits to `V1_1..V1_29`, `pom.xml`, `application.yml`, `backend/libs/**`, `pricing-service/**`, `crm-service/**`, `order-service/**`, `quote-service/**`, `gateway-service/**`, `frontend/**`, `docker-compose.yml`, `Jenkinsfile`, `.github/**`, `docs/ci-contract.yaml`, or `scripts/**`).

---

## 5. Unsigned-Off Standing Holds Verification (`44ae1462`)

| Standing Hold (NOT Signed Off) | Expected | Verified `path:line` on `44ae1462` | Status |
|---|---|---|---|
| `approvals.legacy-local-read-enabled` (ADR-005) | `true` | `backend/services/quote-service/src/main/resources/application.yml:94-95` | **INTACT** |
| `opencrm.jev.*.enabled` (ADR-014/015) | `false` | `backend/services/quote-service/src/main/resources/application.yml:107-119`; `backend/services/crm-service/src/main/resources/application.yml:109-127`; `backend/services/approval-routing/src/main/resources/application.yml:72-84`; `backend/services/ai-service/src/main/resources/application.yml:56-60` | **INTACT** |
| `opencrm.pricing.ramp.enabled` & `acv-version` (ADR-023) | `false` / `legacy` | `backend/services/pricing-service/src/main/resources/application.yml:107-119` (`:110`, `:113`); `backend/services/quote-service/src/main/resources/application.yml:120-122` | **INTACT** |
| `opencrm.saga.enabled` (G03) | `false` | `backend/services/order-service/src/main/resources/application.yml:37-38` | **INTACT** |
| `opencrm.outbox.relay.enabled` (ADR-018/025 D-07) | `false` | `backend/libs/common/src/main/java/com/opencrm/common/event/OutboxProperties.java:14-25`; `OutboxRelayAutoConfiguration.java:45,50` | **INTACT** |
| `opencrm.crm.*.kafka.enabled` | `false` | `backend/services/crm-service/src/main/resources/application.yml:139-146` | **INTACT** |
| `opencrm.amendment.s4.enabled` & `document-path-tenants` | `false` / `""` | `backend/services/contract-asset-management/src/main/resources/application.yml:85-90` | **INTACT** |
| `frontend/proxy.conf.json` & `frontend/package.json` | `:8080` / 0 `@ngrx/*` | `frontend/proxy.conf.json:1-26`; `frontend/package.json:1-84` | **INTACT** |

---

## 6. In-Flight Wave 10 Deliverables & Wave 10 Completion-Gate Checklist

The following items are **IN-FLIGHT IN WAVE 10** (not landed on `44ae1462`; zero Wave 10 citations fabricated):
1. **`W10.1` (`w01` — Single Atomic Owner):** Promotes `USAGE_INGESTED_V1` & `USAGE_RATED_V1` from `RESERVED` to `PUBLISHED` (+ `published-schemas.txt`), adds `com.opencrm:audit` to CAM `pom.xml`, adds CAM `V1_31` + non-`CASCADE` rollback (`rated_usage_periods`, `capacity_trueup_assessments`, `audit_entries` + append-only triggers), wires single outbox emitters (`OutboxUsageIngestionEventPublisher` replacing `LoggingUsageIngestionEventPort`, `OutboxUsageRatedEventPublisher`), adds `@Transactional(isolation = Isolation.SERIALIZABLE)` persistence & fail-closed REST endpoints under `com.opencrm.contract.usage.persistence/**`, and updates `UsageIngestionIntegrationTest.java` (`outboxCount == 1` + `.target("1.30")`).
2. **`W10.2` (`w02`):** Aligns `docs/backlog/REQ-usage-tier-rating.md` interval notation to `[0, U_1]` / `(L_k, U_k]` matching `RateTierEvaluator` & `UsagePeriodRateCalculator`, and adds `RateTierDeterminismAndParityTest` in `pricing-service`.

### Wave 10 Completion-Gate Checklist (for `open-crm-cpq-orch` & `open-crm-cpq-dec`)

- [ ] **Flyway Order:** `bash scripts/ci/check-flyway-order.sh` passes across `pricing-service` (`V20`) and CAM (`V1_30`, `V1_31`).
- [ ] **Full 19/19 Backend Unit Reactor CI:** `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash scripts/ci/backend-unit.sh` passes all 19 backend modules (`0` Testcontainers started, `EventContractFitnessTest` + `PublishedSchemaCompatibilityTest` + `PublishedPayloadToleranceTest` green after `RESERVED -> PUBLISHED` promotion).
- [ ] **Install `libs/common` Snapshot Post-Merge:** `cd backend && JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -DskipTests -Djacoco.skip=true install -pl libs/common -am`.
- [ ] **Docker PostgreSQL 16 Integration Proof:**
  - `pricing-service`: `RateTier*IntegrationTest` PASS (`V20` migrate/rollback/re-migrate + JWT/overlap/tenancy).
  - `contract-asset-management` (`SPRING_PROFILES_ACTIVE=test`): `Usage*IntegrationTest` (`V1_30`/`V1_31` rollbacks, `UsageIngested`/`UsageRated` outbox rows, `PERIOD_FROZEN` 409, BC-20 `AuditTrailService.verifyChainIntegrity().intact() == true`, DB trigger rejecting `UPDATE`/`DELETE` on `audit_entries`), `DocumentApply*IntegrationTest`, `*S4*IntegrationTest`, and `*Def5821*IntegrationTest` ALL PASS.
- [ ] **Standing-Holds Final Diff Guard (`d4ec6569..HEAD`):** Confirm zero unauthorized edits to dual-read, Jev, ramp/ACV, saga, outbox relay, CRM Kafka, S4 defaults off/empty, `gateway-service`, `frontend/proxy.conf.json`, `docker-compose.yml`, `Jenkinsfile`, `.github/**`, `docs/ci-contract.yaml`, or `scripts/ci/**`.

---

## 7. Non-Blocking Observations & Known Verification Gaps

1. **Non-Blocking `W09.1` Implementation Notes:**
   - Service/controller method name is `UsageIngestionService.ingest(...)` (`UsageIngestionService.java:137`) / `UsageIngestionController.ingest(...)` (`UsageIngestionController.java:69`, OpenAPI summary `"IngestUsage"` `:67`).
   - Under a simultaneous identical-payload race on `uq_usage_records_tenant_idempotency`, `UsageIngestionService.java:215-220` maps `DataIntegrityViolationException` directly to `409 IDEMPOTENCY_CONFLICT` (fail-closed; zero duplicate rows or events).
2. **Docs-Only Audit Scope (`W10.3`):** On `44ae1462`, this audit directly ran `bash scripts/ci/check-flyway-order.sh` (`PASS`) plus programmatic `file:line` and `git diff` verification across all 43 Wave 09 files; Wave 09 Maven unit/IT counts in §1 are attributed to the Wave 09 post-merge verification gate (no concurrent `mvnw` runs launched from `w03`).
3. **GitNexus Index Absent in Isolated Worktree:** `.gitnexus/` is absent inside `/home/nimo/worktrees/factory-live/open-crm-cpq/20261207-123040/w03`, so GitNexus `impact` / `detect-changes` could not be executed locally; all file-scope, interface-parity, and standing-hold checks were verified via `git diff`, `rg`, and line-by-line inspection on `44ae1462`.
