# Wave 08 Acceptance Verification Audit Report (`DRG-337`, `DRG-582`/`DRG-625`/`DRG-628`, `DRG-687`/`ADR-041`, `libs/common` Usage Contracts)

- **Audit Task:** Wave 09 `W09.3` (Read-Only Wave 08 Acceptance Verification Audit)
- **Governance Anchor:** Owner `drg` verbatim sign-off (`2026-12-07 23:00 UTC` / `18:00 EST`) and `DEC-013` (Waves 08–10 Pre-Calibration & DoD Rubric)
- **Verified Base SHA:** `0d4610529d15ec6da06632b339b27769e73f1773` (`0d461052` — `factory(wave-08): merge w02 - DRG-582 DEF-582-1 fix and DRG-625/DRG-628 S4 rollout controls`)
- **Audited Diff Range:** `d4ec6569..0d461052` (45 files: 19 `pricing-service`, 9 `contract-asset-management`, 7 `libs/common`, 10 `docs`)
- **Audit Scope:** Strictly docs-only report grounded on `0d461052`. Zero edits to `backend/**`, `frontend/**`, `docs/adr/**`, `docs/backlog/**`, `docs/renewals-amendments/**`, or existing `docs/plans/**`.
- **Overall Verdict on `0d461052`:** **PASS — ALL WAVE 08 DELIVERABLES & UNSIGNED-OFF STANDING HOLDS VERIFIED** (with 3 non-blocking doc-vs-code micro-discrepancies surfaced in §6 for Wave 09/10 parity).

---

## 1. Base-SHA Honesty & Roadmap Status Rollup (`0d461052`)

| Track / Deliverable | Scope | Status on `0d461052` | Verification Grounding |
|---|---|---|---|
| **Wave 08 — `DRG-337` (`W08.1`)** | `pricing-service` `V20` + rollback + `RateTier*` + DTO API + security + Postgres 16 ITs | **LANDED & VERIFIED** | Merge `2f6ea855` (`afbb229c`): 19 added files; `scripts/ci/check-flyway-order.sh` PASS; 13 new `@Test` methods; Wave 08 gate verified 976/976 unit + 2/2 Postgres 16 IT PASS. |
| **Wave 08 — `REQ-usage-tier-rating.md` (`W08.3`)** | Dedicated `REQ-PRC-002` closing `DRG-337` `OQ-337-1` | **LANDED & VERIFIED** | Merge `b0435378` (`11135e28`): `docs/backlog/REQ-usage-tier-rating.md:1-185`. |
| **Wave 08 — `libs/common` `RESERVED` Usage Contracts (`W08.3`)** | `USAGE_INGESTED_V1` + `USAGE_RATED_V1` (`RESERVED`), DTOs, `KafkaTopics`, tests | **LANDED & VERIFIED** | Merge `b0435378` (`11135e28`): 7 files; `published-schemas.txt` untouched; Wave 08 gate verified 421/421 `libs/common` tests PASS. |
| **Wave 08 — `DRG-687` (`ADR-041` + 7 Brief Sign-Offs, `W08.3`)** | Accept `ADR-041` Option `(a)` + `docs/adr/README.md` + 7 briefs with verbatim `drg` sign-off | **LANDED & VERIFIED** | Merge `b0435378` (`11135e28`): 9 modified doc files; zero blank owner slots in `ADR-041`; zero extraction code/module/route added. |
| **Wave 08 — `DRG-582` (`DEF-582-1`) + `DRG-625`/`DRG-628` (`W08.2`)** | Locked `hasPriorUnitProgressUnderLock` (`APPLIED \|\| BLOCKED`), configurable fail-closed `AssetLifecycleReadiness`, `Admin` apply controller | **LANDED & VERIFIED** | Merge `0d461052` (`71f740b5`): 9 files, zero CAM Flyway migrations (`V1_29` tip preserved); 18 new test methods (25 executions); Wave 08 gate verified 733/733 CAM unit + 41/41 Postgres 16 S4 IT PASS. |
| **Wave 09 — `DRG-557` + `DRG-470` (`W09.1`)** | CAM `V1_30__create_usage_meter_tables.sql` + rollback + `com.opencrm.contract.usage.ingestion/**` | **IN-FLIGHT IN WAVE 09** | Owned by `w01` — **not present on `0d461052`**; zero citations fabricated. |
| **Wave 09 — `DRG-471` + `DRG-569` Pure Calculators (`W09.2`)** | CAM `com.opencrm.contract.usage.rating/**` (`UsagePeriodRateCalculator`, `CapacityTrueUpPolicyCalculator`) | **IN-FLIGHT IN WAVE 09** | Owned by `w02` — **not present on `0d461052`**; zero citations fabricated. |
| **Wave 10 — Atomic `PUBLISHED` Promotion & Persistence (`W10.1`+)** | CAM `V1_31__create_rated_usage_and_trueup_tables.sql` + `com.opencrm:audit` (`audit_entries` + append-only trigger) + `USAGE_INGESTED_V1`/`USAGE_RATED_V1` `RESERVED -> PUBLISHED` (+ `published-schemas.txt`) + single outbox emitters + `RateUsage`/`GetUsageSummary`/`EvaluateTrueUp` APIs | **UPCOMING IN WAVE 10** | Scheduled per `DEC-013` §4 — **not present on `0d461052`**; zero citations fabricated. |

---

## 2. Track 1a — `DRG-337` (`pricing-service` `V20` + `RateTier*`) & `REQ-usage-tier-rating.md`

### 2.1 Flyway `V20` & Manual Rollback (`pricing-service`)

| Requirement (`DEC-013` §3 & Wave 08 `W08.1`) | Status | Verified Evidence (`0d461052`) |
|---|---|---|
| `V20__create_rate_tier_schedules.sql` creates `pricing.rate_tier_schedules` + `pricing.rate_tiers` with `btree_gist` non-overlap constraint & `UNIQUE (schedule_id, tier_order)` | **PASS** | `backend/services/pricing-service/src/main/resources/db/migration/V20__create_rate_tier_schedules.sql:1,7` (`SET search_path TO pricing;`, `btree_gist`), `:9-51` (`rate_tier_schedules`, `tier_model IN ('GRADUATED', 'VOLUME', 'STAIRSTEP')` `:36-37`, `rate_tier_schedules_no_overlap` `EXCLUDE USING gist` `:42-50`), `:61-81` (`rate_tiers`, `uq_rate_tiers_schedule_order` `:79-80`). |
| Manual rollback drops child then parent in one transaction without `CASCADE` and removes `version = '20'` history row | **PASS** | `backend/services/pricing-service/src/main/resources/db/rollback/V20__drop_rate_tier_schedules.sql:6-19` (`BEGIN;` `:6`, `SET LOCAL search_path TO pricing;` `:8`, drops `rate_tiers` `:11` then `rate_tier_schedules` `:15` with zero `CASCADE`, deletes `version = '20'` `:17`, `COMMIT;` `:19`). Verified via `bash scripts/ci/check-flyway-order.sh` (`Flyway order check OK against origin/main`) and Postgres 16 migrate/rollback/re-migrate IT (`RateTierIntegrationTest.java:242-312`). |
| Existing `V1..V19`, `application.yml`, ramp engine, `usage-overage-charge.drl`, and `golden/**` untouched | **PASS** | `git diff d4ec6569..0d461052 -- backend/services/pricing-service` contains strictly 19 Added (`A`) files; 0 existing files modified. |

### 2.2 Deterministic `RateTierEvaluator`, API & Security (`ADR-006`, `ADR-016`, `ADR-023` D-09)

| Requirement | Status | Verified Evidence (`0d461052`) |
|---|---|---|
| Domain entities & repository (`GRADUATED`, `VOLUME`, `STAIRSTEP`) | **PASS** | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ratetier/RateTierModel.java:14-16`; `RateTierSchedule.java:27-79`; `RateTier.java:22-56`; `RateTierScheduleRepository.java:15-46` (tenant-scoped `findByUuidAndTenantIdAndDeletedFalse`, `findLiveByKey`, `findEffective`). |
| Contiguous validation starting at `0`, strictly increasing bounds, at most one unbounded top tier, non-negative rates/fees/quantity | **PASS** | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ratetier/RateTierEvaluator.java:43-49` (codes & `HALF_UP` scales 4/2), `:87-149` (`validateAndNormalizeTiers`, throwing `400 INVALID_RATE_TIER_SCHEDULE` `:422-424`), `:169-181` (`400 INVALID_USAGE_QUANTITY` `:426-428`). |
| Deterministic `GRADUATED` / `VOLUME` / `STAIRSTEP` calculation emitting `PriceElement`s, breakdowns & 64-hex SHA-256 `traceDigest` | **PASS** | `RateTierEvaluator.java:189-241` (`GRADUATED` marginal slices + zero-usage element), `:242-266` (`VOLUME` all-units via `findMatchingBracket` `:315-328`), `:267-289` (`STAIRSTEP` flat bracket fee), `:330-335` (`runningUnitRate`), `:362-416` (`computeTraceDigest` canonical `SHA-256`). |
| Fail-closed DTO-only REST API (`/api/v1/pricing/rate-tiers`), JWT `tid` `403 TENANT_REQUIRED`, `409 RATE_TIER_SCHEDULE_OVERLAP`, cross-tenant `404` | **PASS** | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ratetier/RateTierController.java:52,58-107` (4 endpoints), `:109-124` (`requireTenantFromToken` -> `403 TENANT_REQUIRED`); `RateTierService.java:43-172` (create with `409 RATE_TIER_SCHEDULE_OVERLAP` `:29,97-101`, tenant-scoped `getByUuid`/`resolve`/`evaluate` -> cross-tenant `404`); DTO records `CreateRateTierScheduleRequest.java:20-32`, `EvaluateRateTierRequest.java:18-26`, `RateTierScheduleDto.java:10-24`, `RateTierEvaluationResponse.java:16-32`. |
| Separate `OpenCrmSecurityCustomizer` (`Admin` writes; commercial + `Internal.Invoke` reads/evaluate) leaving `PricingRoleSecurityConfiguration` untouched | **PASS** | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ratetier/RateTierSecurityConfiguration.java:25-51` (`READ_AND_EVALUATE_ROLES` `:29-31`, `GET` + `/evaluate` `:41-47`, `Admin` writes `:48-51`). |
| Unit, security & PostgreSQL 16 Testcontainers IT coverage (13 `@Test`) | **PASS** | `backend/services/pricing-service/src/test/java/com/opencrm/pricing/ratetier/RateTierEvaluatorTest.java:45-260` (`7` `@Test`: all 3 models, rounding, 20x shuffled replay, fail-closed validation); `RateTierSecurityTest.java:202-330` (`4` `@Test`: `401`, RBAC matrix + ignored spoofed body `tenantId`, blank `tid` `403`, cross-tenant `404`); `RateTierIntegrationTest.java:118-312` (`2` `@Test`: full Postgres 16 lifecycle + overlap `409` + `V20` migrate/rollback/re-migrate + DB `btree_gist` check). |
| Dedicated `docs/backlog/REQ-usage-tier-rating.md` closing `OQ-337-1` | **PASS** | `docs/backlog/REQ-usage-tier-rating.md:3-16` (`REQ-PRC-002`, `Accepted` by `drg` `2026-12-07 23:00 UTC` + verbatim sign-off), `:20-40` (scope & explicit non-overlap table), `:44-70` (`V20` & validation), `:74-146` (math, worked examples, precision & trace), `:150-164` (API/RBAC), `:168-172` (`BC-09-03` `DRG-471` snapshot handoff), `:176-185` (standing holds). |

---

## 3. Track 1 Slice 1 — `backend/libs/common` `RESERVED` Usage Contracts

| Requirement (`DEC-013` §3 & Wave 08 `W08.3`) | Status | Verified Evidence (`0d461052`) |
|---|---|---|
| `KafkaTopics.USAGE_INGESTED` & `KafkaTopics.USAGE_RATED` constants | **PASS** | `backend/libs/common/src/main/java/com/opencrm/common/event/KafkaTopics.java:187` (`"cpq.contract.usage.ingested"`), `:189` (`"cpq.contract.usage.rated"`). |
| `UsageIngestedEvent` (14 fields) & `UsageRatedEvent` (17 fields) with `@JsonIgnoreProperties(ignoreUnknown = true)` & `@JsonInclude(NON_NULL)` | **PASS** | `backend/libs/common/src/main/java/com/opencrm/common/event/dto/UsageIngestedEvent.java:18-35`; `backend/libs/common/src/main/java/com/opencrm/common/event/dto/UsageRatedEvent.java:19-39`. |
| Registered as `Status.RESERVED` (`Kind.EVENT`, owner `contract-asset-management`) in `EventContractRegistry.ALL` | **PASS** | `backend/libs/common/src/main/java/com/opencrm/common/event/EventContractRegistry.java:63-64`, `:561-562` (`USAGE_INGESTED_V1`), `:569-570` (`USAGE_RATED_V1`), `:643-644` (`ALL`), `:660-662` (`reserved(...)`). |
| `published-schemas.txt` untouched (no `RESERVED` entries added) | **PASS** | `backend/libs/common/src/test/resources/event-contracts/published-schemas.txt:1-719` has 0 diff in `d4ec6569..0d461052` (promotion to `PUBLISHED` deferred to Wave 10 atomic owner). |
| Registry, topic & contract test coverage | **PASS** | `backend/libs/common/src/test/java/com/opencrm/common/event/EventContractRegistryTest.java:174-175` (`wireIsPinned`), `KafkaTopicsTest.java:58-59`, `backend/libs/common/src/test/java/com/opencrm/common/event/dto/UsageEventContractTest.java:38-254` (`5` `@Test`: registry alignment, `BigDecimal` round-trip, `NON_NULL` omission, unknown-field tolerance). |

---

## 4. Track 2 — `DRG-687` (`ADR-041` Accepted) & 7 Owner Sign-Off Briefs

| Document | Status | Verified Evidence (`0d461052`) |
|---|---|---|
| `docs/adr/ADR-041-opportunity-service-extraction.md` | **PASS** | `:3,5-6` (`Status: Accepted` `2026-12-07 23:00 UTC`, Option `(a)` across `Q-01`–`Q-07` — keep Opportunity/`Deal` in `crm-service`, keep `/api/v1/deals`, preserve all 6 FKs and `crm` schema, mirror `ADR-038`), `:25-31` (verbatim `drg` sign-off), `:33` (explicit zero extraction module/schema/route change & standing holds untouched), `:77,87,98,112,123,131,139` (`Q-01..Q-07` populated), `:172-178` (adopted acceptance criteria); 0 blank owner slots remain. |
| `docs/adr/README.md` | **PASS** | `:45` updates `ADR-041` row from `Proposed` to `**Accepted** 2026-12-07 — option (a)...` matching `ADR-038` formatting. |
| `docs/renewals-amendments/prereq/story-drg-337-usage-tier-decision-brief.md` | **PASS** | `:3-4` (`Status: Accepted` / `Owner decision`), `:6-16` (`Owner Sign-Off` block: verbatim quote `:8-12`, adopted `OQ-337-1..14` + `REQ-usage-tier-rating.md` `:14`, standing holds untouched `:16`). |
| `docs/renewals-amendments/prereq/story-drg-557-capacity-meter-decision-brief.md` | **PASS** | `:7-8` (`Status: Accepted` / `Owner decision`), `:10-20` (verbatim quote `:12-16`, adopted `OQ-557-1..6` + `OQ-557-IMPL` `:18`, standing holds untouched `:20`). |
| `docs/renewals-amendments/prereq/story-drg-569-capacity-true-up-decision-brief.md` | **PASS** | `:3-4`, `:6-16` (verbatim quote `:8-12`, adopted `OQ1..OQ11` `:14`, standing holds untouched `:16`). |
| `docs/plans/drg-470-idempotent-usage-ingestion-decision-brief.md` | **PASS** | `:3,5`, `:8-18` (verbatim quote `:10-14`, adopted `OQ-470-1..4` `:16`, standing holds untouched `:18`). |
| `docs/plans/drg-471-rate-usage-per-period-decision-brief.md` | **PASS** | `:3,5`, `:8-18` (verbatim quote `:10-14`, adopted `OQ-471-1..7` `:16`, standing holds untouched `:18`). |
| `docs/renewals-amendments/prereq/story-drg-582-s4-document-apply-decision-brief.md` | **PASS** | `:3-4`, `:6-16` (verbatim quote `:8-12`, adopted `OQ-582-*` + `DEF-582-1` `:14`, standing holds untouched `:16`). |
| `docs/renewals-amendments/prereq/story-drg-625-s4-enablement-decision-brief.md` | **PASS** | `:3-4`, `:6-16` (verbatim quote `:8-12`, adopted `OQ-625-*` + `DRG-628` `:14`, standing holds untouched `:16`). |

---

## 5. Track 3 — `DRG-582` (`DEF-582-1`) & `DRG-625` / `DRG-628` (`contract-asset-management`)

| Requirement (`DEC-013` §2 & Wave 08 `W08.2`) | Status | Verified Evidence (`0d461052`) |
|---|---|---|
| **`DEF-582-1` Part 1 (Locked `lockAndRefresh` prior-progress check)** | **PASS** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/DocumentApplyOrchestrator.java:171-176` executes `hasPriorUnitProgressUnderLock(applyDocument.getId())` inside `unitTransaction` (`:427-438`), calling `lockAndRefresh(documentId)` (`:222-227`: `gateway.lockDocument` + `entityManager.clear()`) before reloading `AmendmentDocument`, eliminating the unlocked OSIV stale-read window. |
| **`DEF-582-1` Part 2 (Crash-resume parity `APPLIED \|\| BLOCKED` -> `APPLY_BLOCKED` HTTP 200; zero prior stays `409 DIGEST_CONFLICT`)** | **PASS** | `DocumentApplyOrchestrator.java:435-437` checks `APPLIED || BLOCKED`; prior progress routes to `blockDigestConflict` (`:177-186,375-425`) and `finalizeUnderLock` (`:189-201,238-262,679-688` -> `APPLY_BLOCKED` HTTP 200); zero prior progress audits & rethrows `409 DIGEST_CONFLICT` (`:174-175,508-509`). |
| **`DRG-625` Configurable fail-closed `AssetLifecycleReadiness` + per-tenant allow-list** | **PASS** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/AssetLifecycleReadiness.java:21-25,30-33` (no-arg defaults `false`/`Set.of()`), `:35-41` (`@Autowired` binding `opencrm.amendment.s4.enabled:false` & `opencrm.amendment.routing.document-path-tenants:`), `:44-62` (`isReady`, `isTenantScoped`=`true`, fail-closed `isReadyForTenant`); enforced at all 3 orchestrator sites (`DocumentApplyOrchestrator.java:298-300,385-387,440-444,468-471`) with `503 ASSET_LIFECYCLE_HOLD`. `backend/services/contract-asset-management/src/main/resources/application.yml:85-90` defaults `false` / empty. |
| **`DRG-628` Role-gated `Admin` apply controller keeping `/internal/**` strictly `Internal.Invoke`** | **PASS** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/controller/AmendmentAdminApplyController.java:37,45-65` (`POST /api/v1/contracts/amendments/{amendmentId}:apply`), `:78-91` (`requireTenant` JWT `tid` -> `403 TENANT_REQUIRED`); `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/security/DocumentApplyAdminSecurityConfiguration.java:13-24` (`Admin` via `EntraRoleAuthorities`); `DocumentApplyController.java:35,43-54` untouched on `/internal/**`. |
| **Zero CAM Flyway migrations in Wave 08 (`V1_29` tip preserved)** | **PASS** | `git diff d4ec6569..0d461052 -- backend/services/contract-asset-management/src/main/resources/db/migration/` is empty; tip remains `V1_29__create_renewal_opportunities.sql`. |
| **Unit, security & PostgreSQL 16 Testcontainers IT coverage (18 test methods / 25 executions)** | **PASS** | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/Def5821CrashResumeIntegrationTest.java:112-187` (`2` `@Test`, stale OSIV holder + `[BLOCKED, DIGEST_CONFLICT]` -> `200 APPLY_BLOCKED` + zero-prior `409`); `S4RolloutEnablementTest.java:35-194` (`5` `@Test`); `S4RolloutEnablementIntegrationTest.java:91-180` (`3` `@Test`, opted-in `200`, non-opted-in `503`, RBAC/blank-`tid`/cross-tenant `404`); `AmendmentAdminApplyAuthorizationTest.java:97-203` (`7` `@Test` + `1` `@ParameterizedTest` × 8 roles = 15 executions). |

---

## 6. Unsigned-Off Standing Holds Verification (`0d461052`) & Non-Blocking Observations

### 6.1 Standing Holds Matrix (100% Intact on `0d461052`)

| Standing Hold (NOT Signed Off) | Expected | Verified `path:line` on `0d461052` | Status |
|---|---|---|---|
| `approvals.legacy-local-read-enabled` (ADR-005) | `true` | `backend/services/quote-service/src/main/resources/application.yml:94-95` (`${APPROVALS_LEGACY_LOCAL_READ:true}`) | **INTACT** |
| `opencrm.jev.*.enabled` (ADR-014/015) | `false` | `backend/services/quote-service/src/main/resources/application.yml:107-119`; `backend/services/crm-service/src/main/resources/application.yml:109-127`; `backend/services/approval-routing/src/main/resources/application.yml:72-84`; `backend/services/ai-service/src/main/resources/application.yml:56-60` | **INTACT** |
| `opencrm.pricing.ramp.enabled` & `acv-version` (ADR-023) | `false` / `legacy` | `backend/services/pricing-service/src/main/resources/application.yml:107-119` (`acv-version: legacy` `:110`, `ramp.enabled: false` `:113`); `backend/services/quote-service/src/main/resources/application.yml:120-122` | **INTACT** |
| `opencrm.saga.enabled` (G03) | `false` | `backend/services/order-service/src/main/resources/application.yml:37-38` (`${OPENCRM_SAGA_ENABLED:false}`) | **INTACT** |
| `opencrm.outbox.relay.enabled` (ADR-018/025 D-07) | `false` | `backend/libs/common/src/main/java/com/opencrm/common/event/OutboxProperties.java:14-25` (`enabled = false`); `OutboxRelayAutoConfiguration.java:45,50` | **INTACT** |
| `opencrm.crm.*.kafka.enabled` | `false` | `backend/services/crm-service/src/main/resources/application.yml:139-146` (`quote-accepted` & `renewal-opportunity` both `false`) | **INTACT** |
| `opencrm.amendment.s4.enabled` & `document-path-tenants` | `false` / `""` | `backend/services/contract-asset-management/src/main/resources/application.yml:85-90` (`:88`, `:90`) | **INTACT** |
| `frontend/proxy.conf.json` & `frontend/package.json` | `:8080` / 0 `@ngrx/*` | `frontend/proxy.conf.json:1-26` (all routes -> `http://localhost:8080`); `frontend/package.json:1-84` (0 `@ngrx/*` entries) | **INTACT** |
| Protected services & CI files untouched in `d4ec6569..0d461052` | 0 edits | Verified empty diff across `gateway-service`, `crm-service`, `order-service`, `quote-service`, `frontend/**`, `docker-compose.yml`, `backend/docker-compose.yml`, `Jenkinsfile`, `.github/**`, `docs/ci-contract.yaml`, `scripts/**`. | **INTACT** |

### 6.2 Non-Blocking Observations (Parallel Wave 08 Authoring Alignment)

Three minor doc-vs-code wording differences arose between `docs/backlog/REQ-usage-tier-rating.md` (`w03`) and `pricing-service` (`w01`) authored in parallel — none break `DEC-013` or Wave 08 tests, and all are recorded here for clean Wave 09/10 `DRG-471` parity:

1. **`VOLUME` / `STAIRSTEP` exact-boundary convention (`Q == upperBound`):** `docs/backlog/REQ-usage-tier-rating.md:76,102,119` states half-open `[L_k, U_k)`, whereas `RateTierEvaluator.java:29-31,315-328` implements `[0, U_1]` for tier 1 and `(L_k, U_k]` for `k > 1` (inclusive upper bound, asserted in `RateTierEvaluatorTest.java:107-113`; `GRADUATED` is identical under both conventions). Wave 09 `DRG-471` `UsagePeriodRateCalculator` should align explicitly with `RateTierEvaluator.java:315-328` for quoting-to-rating parity.
2. **Pricing `tenant_id` column & JWT `tid` validation:** `docs/backlog/REQ-usage-tier-rating.md:49,163` describes `tenant_id` as `UUID`, whereas `V20__create_rate_tier_schedules.sql:12,28-29` stores non-blank `VARCHAR(128)` (matching `pricing-service` `V17__contracted_prices.sql`) and `RateTierController.java:114-118` rejects missing/blank `tid` without UUID regex enforcement.
3. **Field naming & benign ADR heading:** `REQ-usage-tier-rating.md:142` calls the breakdown quantity `appliedQuantity` while `RateTierBreakdownDto.java:12` uses `quantityInTier` (and `RateTierEvaluationResponse.java:17-18` uses `scheduleUuid`/`scheduleVersion` vs `UsageRatedEvent.java:35-36` `rateScheduleUuid`/`rateScheduleVersion`); `ADR-041-opportunity-service-extraction.md:156` retains the benign historical subheading label `*(Proposed recommendation)*` inside the Consequences narrative despite all `Q-01..Q-07` decisions being `Accepted`.

---

## 7. Known Verification Gaps (Explicit Disclosure)

1. **Test Execution Scope of This Audit (`W09.3`):** On `0d461052`, this docs-only audit directly executed `bash scripts/ci/check-flyway-order.sh` (`PASS`) and programmatic line-by-line + `git diff` verification across all 45 Wave 08 files; Wave 08 Maven unit and PostgreSQL 16 Testcontainers test totals referenced in §1 (`libs/common` 421/421, `pricing-service` 976/976 unit + 2/2 IT, CAM 733/733 unit + 41/41 S4 IT) reflect the Wave 08 post-merge verification gate recorded prior to Wave 09 dispatch (no concurrent `mvnw` runs were launched from `w03` during Wave 09).
2. **In-Flight Wave 09 & Upcoming Wave 10 Scope:** `W09.1` (`V1_30` + `usage/ingestion/**`), `W09.2` (`usage/rating/**`), and Wave 10 (`V1_31`, `com.opencrm:audit`, `RESERVED -> PUBLISHED` promotion) are not on `0d461052` and will be audited after their respective merges.
3. **GitNexus Index Absent in Isolated Worktree:** `.gitnexus/` is absent inside `/home/nimo/worktrees/factory-live/open-crm-cpq/20261207-123040/w03`, so GitNexus `impact` / `detect-changes` could not be executed locally; all file-scope, symbol, and standing-hold checks were verified via `git diff`, `rg`, and line-by-line file inspection on `0d461052`.
