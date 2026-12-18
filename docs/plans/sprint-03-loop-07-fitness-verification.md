# Sprint 3 Loop 7 fitness verification

**DEC-058 as amended by DEC-060** · 11 issues · Frozen code snapshot

| Revision | Commit |
| --- | --- |
| Comparison upstream | `67f1e7c5bfc7ce421f4039e6886a8aeffe0e963c` |
| Frozen code | `f68cc864917eb3f333a127c9160933e1ec4fa45c` |

**Exact-head PR check and PR integration on PostgreSQL 16 are pending.** These results cover the frozen code before either verification report. Repeat local checks on the documentation-inclusive candidate. See `sprint-03-loop-07-acceptance-verification.md` for issue-level behavior.

The upstream diff spans **43 files** (+3,103 / −256) across pricing (27), contract and asset management (CAM, 14) and documentation (2). The focused run passed **460 tests** with zero failures, errors or skips. Its 36 selectors produced 38 module-specific reports. CAM and pricing each ran `MinimumSpendTest` (4 each) and `CommitmentSecurityTest` (4 and 1 respectively). The focused counts overlap the full reactor.

## Evidence by criterion

| Criterion | Observed result | Source or test |
| --- | --- | --- |
| L7-R07 | **Preserved.** DEC-060 deferred DRG-1082 without replacement. No change to `buildWaterfall`, calculation trace v1, the five test sources or the 101 replay, 5 execute and 1 ACV fixtures. All 96 expectations at risk retained their hashes. The five pricing suites passed 126/126. Release-check v1/v2 identify separate evidence digests. | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/PricingExecutionService.java:960-965` · `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/trace/CalculationTrace.java:39` · `backend/services/pricing-service/src/main/java/com/opencrm/pricing/releasecheck/ReleaseSimulation.java:20-22` |
| L7-R08 | **Zero protected edits** across all paths listed below. SSP, release-check, pooling, allocation, minimum spend, ramp, Jev and saga remain off by default. All 37 security, event and role checks passed. | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/pooling/PoolingProperties.java:19-29` · `backend/services/pricing-service/src/test/java/com/opencrm/pricing/config/PricingRoleSecurityTest.java:341-352` |
| L7-R09 | **Static checks passed.** Flyway order passed. CAM V1_47 adds two checked, non-null version columns defaulting to `v1`. R1_47 locks both tables in one transaction, rejects unsupported versions and removes only those constraints, columns and matching history row. No new tables or nested migration directories. `CONTRACT_TABLES` stayed unchanged. All 92 rollback scripts were free of executable `CASCADE`. Migration owner is @drgamtd0. PG16 execution pending. | `backend/services/contract-asset-management/src/main/resources/db/migration/V1_47__version_commitment_evidence.sql:3-9` · `backend/services/contract-asset-management/src/main/resources/db/rollback/R1_47__drop_commitment_evidence_versions.sql:2-25` · `.github/CODEOWNERS:6` |
| L7-R10 | **2/2 Markdown files passed.** The floor requirement and SSP contract were regular, nonempty UTF-8 files within 2 MiB, free of NULs and conflict markers. All 16 line citations and 8 relative links resolved. The diff passed whitespace checks. | `.github/workflows/docs-validation.yml:77-85` |
| L7-R11 | **Local checks passed on frozen code.** The 19/19-module reactor reported 7,741 tests, 7,739 passed, 0 failures, 0 errors and 2 DRG-949 skips. No Testcontainers starts. A separate clean JDK 25 compile produced 216/216 integration test classes without executing them. Uncached Nx succeeded on 1 build and 21/21 projects each for lint, typecheck and tests. Individual frontend case counts were unavailable. Node passed 205/205 with 0 failures, cancellations or skips. | `scripts/ci/backend-unit.sh:23-30` · `backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/internal/PriceBookInternalResolutionServiceTest.java:338-342` · `backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/internal/PriceBookInternalResolutionServiceTest.java:366-368` · `scripts/ci/frontend.sh:16-26` |
| L7-R12 | **Pending.** Require successful Backend Unit, Frontend, Frontend npm audit and flyway-order jobs plus Backend Integration (PR path filter) on the exact candidate. Verify run URLs, head, base and current merge ref. Inspect downloaded Surefire XML for actual execution, failures, errors and skips. | `.github/workflows/pr-check.yml:25` · `.github/workflows/pr-check.yml:79` · `.github/workflows/pr-check.yml:95` · `.github/workflows/pr-check.yml:112-113` · `.github/workflows/pr-integration.yml:15-23` · `.github/workflows/pr-integration.yml:59-70` |
| L7-R13 | **HIGH.** The index matched the frozen commit. The upstream comparison and uncapped slices reconcile 43 files, 278 symbols and 11 affected processes. The all-scope scan found no outstanding changes and the tree was clean. Graph coverage remains limited. | `AGENTS.md:10-14` · `backend/services/pricing-service/src/test/java/com/opencrm/pricing/releasecheck/ReleaseCheckTest.java:389-399` |

## PostgreSQL 16 evidence still required

- **CAM.** `CommitmentLedgerIntegrationTest` pins 1.47 for a populated upgrade, guarded rollback and re-migration, and checks an 11-entry audit chain. `AssetLifecycleScheduleIntegrationTest` expects 1.47 on both databases. See `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/commitment/CommitmentLedgerIntegrationTest.java:220-229`, `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/commitment/CommitmentLedgerIntegrationTest.java:239-255`, `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/asset/AssetLifecycleScheduleIntegrationTest.java:81` and `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/asset/AssetLifecycleScheduleIntegrationTest.java:99`.
- **Pricing.** Verify release-store persistence and supersession after restart, plus an inert pooling bean and an unpooled HTTP result with pooling off. See `backend/services/pricing-service/src/test/java/com/opencrm/pricing/releasecheck/ReleaseRunStoreIntegrationTest.java:55-68`, `backend/services/pricing-service/src/test/java/com/opencrm/pricing/lines/QuantityPoolingOffContextIntegrationTest.java:84-91` and `backend/services/pricing-service/src/test/java/com/opencrm/pricing/lines/QuantityPoolingOffContextIntegrationTest.java:106-109`.

## Graph coverage and residual risk

| Slice | Files | Symbols | Affected processes | Corroboration |
| --- | ---: | ---: | ---: | --- |
| CAM | 14 | 85 | 11 | Close and read flows, 29 focused tests |
| Pricing | 27 | 178 | 0 | 195 passing cases across 13 changed test classes, including ARR, HTTP, SSP, release replay, pooling and waterfall |
| Documentation | 2 | 15 | 0 | Both blobs, links and line references checked directly |

**No risk waiver.** HIGH findings include CAM decoding, release comparison, simulation, run, read, replay and draft, pricing adjustments, pool lines and policy, and conversion evaluation. CRITICAL findings include pricing exception handling, shared line requests, waterfall and pool execution, audit and currency rounding. Earlier CRITICAL ARR results conflicted with the rebuilt graph and remain open. MVC dispatch, records, validation, tests, SQL and documents can have UNKNOWN callers. Zero indexed flows cannot establish isolation.

Full-text search was unavailable. Traversal omitted 6,489 of 6,689 entry candidates, skipped 4,261 callees and cut 43 walks. The comparison showed no partial or capped-result warning. Even with a limit of 500 the console displayed only 15 symbol names and 10 flows.

## Reproduction

From the repository root at the frozen code, set `UPSTREAM` to the comparison revision above. Run `git diff --check "$UPSTREAM" HEAD` and `git diff --name-status "$UPSTREAM" HEAD`. The protected diff covers `application*.yml`, `backend/libs/`, `gateway-service/`, `perpetual-maintenance.drl`, `MigrationCreditPolicy.java`, `PricingAuditLog.java`, `PricingRoleSecurityTest.java`, `DocumentApplyOrchestrator.java`, `QuoteDto.java`, `.github/`, `scripts/ci/`, `docs/adr/` and all of `frontend/` including proxy, packages and NgRx.

| Module | Focused selectors and passing cases |
| --- | --- |
| `services/pricing-service` | `DeterministicReplayGoldenMasterTest` 101, `PricingExecuteGoldenFixtureTest` 5, `AcvVersionFloorTest` 3, `ManagedPricingExecutionTest` 13, `PricingWaterfallStepsTest` 4, `PricingRoleSecurityTest` 13 |
| `libs/security` and `libs/common` | `SecurityBaselineFitnessTest` 18 and `EventContractFitnessTest` 6 respectively |

```bash
scripts/ci/check-flyway-order.sh "$UPSTREAM"
(cd backend && ./mvnw -B -T 3 -Punit-tests -am clean test-compile)
scripts/ci/backend-unit.sh
NX_SKIP_NX_CACHE=true scripts/ci/frontend.sh
node .gitnexus/run.cjs status
node .gitnexus/run.cjs detect-changes --scope compare --base-ref "$UPSTREAM" --limit 500 --repo .
node .gitnexus/run.cjs detect-changes --scope all --repo .
git status --porcelain
```
