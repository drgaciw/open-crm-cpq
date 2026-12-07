# DRG-582 (S4: Document-Driven Apply after EXECUTED) — Acceptance Verification & DoD Audit Report

- **Run ID:** `20261207-123040` (Wave 03, Task `W03.1`, Worker `w01`)
- **Verified Git SHA:** `009307cfc3eb131e7d037d8583bcd6dac8e70d89` (branch `factory/20261207-123040/w01`)
- **Verification Date:** `2026-12-07`
- **Verification Mode:** Strictly read-only code/brief/hold audit + live Maven unit & PostgreSQL 16 Testcontainers integration execution under `SPRING_PROFILES_ACTIVE=test` (zero edits to `backend/**`, `frontend/**`, `scripts/**`, or any other `docs/**` file)
- **Governance Frame:** `DEC-005` (Gate W3.0, Gate W3.1, Gate W3.3) & `DEC-006` (`OD-W03-1` Option A), `story-drg-582-s4-document-apply-decision-brief.md` (`OQ-582-1..13`, `OQ-582-IMPL`), `amendment-first-slice-requirements-and-acceptance.md` (`AC-S4-1..AC-S4-9`), `specs/apply-authorization.md` (`AC-S4-10` / `DRG-628`), `specs/partial-apply.md` (`DRG-621`), `story-drg-622`, `story-drg-623`, `specs/lifecycle-intents.md` (`DRG-624`), `story-drg-625`, `drg-626`, `story-drg-627`, `story-drg-941`
- **Host Environment:** Temurin Java 25 (`/home/nimo/.local/share/jdks/temurin-25`), Docker `29.9.3` (Testcontainers PostgreSQL `postgres:16-alpine`, server `16.16`). Shared Maven libraries pre-installed in `~/.m2` (`mvnw install` skipped per orchestrator ruling).
- **GitNexus Disclosure:** `.gitnexus/` is absent in isolated worktree `/home/nimo/worktrees/factory-live/open-crm-cpq/20261207-123040/w01`; no production code symbol was modified. All symbol references, call paths, migrations, and holds were verified directly via source reads and `rg`.

---

## Executive Verdict

| Area | Executable Evidence | Audit Verdict | Governance / Sign-Off Status |
|---|---|---|---|
| **S4 Document-Driven Apply (`DRG-582`)** | **163 / 163 PASS** (127 Docker-free unit + 36 PostgreSQL 16 Testcontainers IT; 0 failures, 0 errors, 0 skipped) | **`AC-S4-1`..`AC-S4-9` PROVEN** (runtime asset-mutating paths intentionally held by `#749` / `DRG-625`); **`AC-S4-10` PARTIAL / HELD** (Option A `Internal.Invoke` baseline proven; person-role allow list awaits `DRG-628` / `DRG-625`) | All 4 landed quality follow-ups (`DRG-621`, `DRG-622`, `DRG-623`, `DRG-624`) are verified in production code AND live passing unit/PostgreSQL 16 ITs. All standing holds are 100% intact. 1 low/medium non-hold crash-resume/OSIV edge case (`DEF-582-1`) is surfaced in §5 for Wave 04 disposition; formal Linear Done & enablement remain owner-gated on `OQ-582-*`, `DRG-625`, `DRG-628`, and `DRG-941`. |

---

## 1. Executed Maven Commands & Exact Test Results

All commands were executed from `/home/nimo/worktrees/factory-live/open-crm-cpq/20261207-123040/w01/backend`.

### Command 1 — S4 & Hold Unit Tests (`-Punit-tests`)

```bash
cd backend && SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 \
  bash ./mvnw -B -Punit-tests test -pl services/contract-asset-management \
  -Dtest="DocumentApply*Test,AssetLifecycleApplyHoldTest"
```

- **Result:** `BUILD SUCCESS` — **Tests run: 118, Failures: 0, Errors: 0, Skipped: 0** (8.890 s; zero Testcontainers launched).

| Test Class | Tests | Pass | Fail / Err / Skip | Time | Primary Coverage |
|---|---:|---:|---:|---:|---|
| `DocumentApplyCorrelationIdTest` (`DRG-303`) | 5 | 5 | 0 / 0 / 0 | 0.952 s | Filter-resolved correlation ID on apply |
| `DocumentApplyBlockedRulesTest` | 2 | 2 | 0 / 0 / 0 | 0.358 s | `AC-S4-6` (`V4`), `AC-S4-7` (`V9`) |
| `DocumentApplyAssetReplayTest` | 3 | 3 | 0 / 0 / 0 | 0.093 s | `AC-S4-3`, `AC-S4-5` asset replay |
| `DocumentApplyTargetContractMembershipTest` | 6 | 6 | 0 / 0 / 0 | 0.027 s | `DRG-623` (`TARGET_CONTRACT_UNSET` vs `MISMATCH` vs `V3`) |
| `DocumentApplyAddRemoveTest` | 2 | 2 | 0 / 0 / 0 | 0.009 s | `AC-S4-5` Add co-term & Remove end-date |
| `DocumentApplyOpenEndedPeriodTest` | 6 | 6 | 0 / 0 / 0 | 0.017 s | `DRG-624` null `effectiveEndDate` open-ended periods |
| `DocumentApplyStateMachineTest` | 1 | 1 | 0 / 0 / 0 | 0.001 s | `AC-S4-8` non-`EXECUTED` refusal |
| `DocumentApplyWiringContextTest` | 1 | 1 | 0 / 0 / 0 | 0.164 s | Spring context wiring + `AssetLifecycleReadiness` default hold |
| `DocumentApplyPartialTest` | 1 | 1 | 0 / 0 / 0 | 0.007 s | `AC-S4-3` partial apply & no-retry guard (`DRG-627`) |
| `AssetLifecycleApplyHoldTest` | 12 | 12 | 0 / 0 / 0 | 0.032 s | `#749` `503 ASSET_LIFECYCLE_HOLD` enforcement |
| `DocumentApplyCustomerAccountGuardTest` | 2 | 2 | 0 / 0 / 0 | 0.005 s | `CUSTOMER_ACCOUNT_UNSET` / `MISMATCH` guards |
| `DocumentApplyUpdateTest` | 3 | 3 | 0 / 0 / 0 | 0.007 s | `AC-S4-4` Update qty 100→80, underflow retire, single-day end |
| `DocumentApplyReplayEvidenceTest` | 13 | 13 | 0 / 0 / 0 | 0.042 s | `AC-S4-2`, `DRG-621` `V1_15` replay evidence & pin checks |
| `DocumentApplyLegacyIsolationTest` | 1 | 1 | 0 / 0 / 0 | 0.010 s | `AC-S4-9` zero legacy references / no `@PreAuthorize` |
| `DocumentApplyTenantGuardTest` | 3 | 3 | 0 / 0 / 0 | 0.009 s | `TENANT_UNSET` / `TENANT_MISMATCH` guards |
| `DocumentApplyAuthorizationTest` | 10 | 10 | 0 / 0 / 0 | 0.680 s | `AC-S4-10` Option A chain + in-CAM refusal matrix |
| `DocumentApplyLedgerMigrationTest` | 1 | 1 | 0 / 0 / 0 | 0.002 s | `V1_12` ledger DDL does not touch `applied_quote_acceptances` |
| `DocumentApplyOrchestratorTest` | 1 | 1 | 0 / 0 / 0 | 0.006 s | `AC-S4-1` two-unit `APPLIED` happy path |
| `DocumentApplyIdempotencyTest` | 22 | 22 | 0 / 0 / 0 | 0.051 s | `AC-S4-2` V13 no-op replay, digest conflict, mock advisory lock |
| `DocumentApplyNullStartDateTest` | 9 | 9 | 0 / 0 / 0 | 0.017 s | Null start date handling & replay determinism |
| `DocumentApplyMidLoopConflictTest` | 14 | 14 | 0 / 0 / 0 | 0.071 s | `DRG-621` mid-loop `DIGEST_CONFLICT` partial 200 vs all-conflict 409 |
| **Subtotal** | **118** | **118** | **0 / 0 / 0** | **8.890 s** | |

---

### Command 2 — Supplementary `QuoteAccepted` Routing & Flag-Off Unit Tests (`-Punit-tests`)

```bash
cd backend && SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 \
  bash ./mvnw -B -Punit-tests test -pl services/contract-asset-management \
  -Dtest="QuoteAcceptedEventRoutingTest,AmendmentRoutingFlagTest" -DfailIfNoTests=false
```

- **Result:** `BUILD SUCCESS` — **Tests run: 9, Failures: 0, Errors: 0, Skipped: 0** (2.182 s; zero Testcontainers launched).

| Test Class | Tests | Pass | Fail / Err / Skip | Time | Primary Coverage |
|---|---:|---:|---:|---:|---|
| `QuoteAcceptedEventRoutingTest` | 9 | 9 | 0 / 0 / 0 | 0.664 s | `AC-S4-9`, `AC-S6-2/S6-3` legacy routing & `document-path-tenants` OFF |

---

### Command 3 — S4 PostgreSQL 16 Testcontainers Integration Tests (`-Pintegration-tests`)

```bash
cd backend && SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 \
  bash ./mvnw -B -Pintegration-tests test -pl services/contract-asset-management \
  -Dtest="DocumentApplyIntegrationTest,DocumentApplyNullStartReplayIntegrationTest,AssetChangeOutboxAndReplayIntegrationTest"
```

- **Result:** `BUILD SUCCESS` — **Tests run: 36, Failures: 0, Errors: 0, Skipped: 0** (23.792 s; PostgreSQL `16.16` via Testcontainers, all 29 CAM Flyway migrations `V1_1`–`V1_28` applied cleanly).

| Test Class | Tests | Pass | Fail / Err / Skip | Time | Primary Coverage |
|---|---:|---:|---:|---:|---|
| `DocumentApplyIntegrationTest` | 32 | 32 | 0 / 0 / 0 | 17.63 s | `AC-S4-1..AC-S4-10`, `DRG-621` mid-loop/replay, `DRG-622` real Postgres `pg_advisory_xact_lock` + OSIV `@RepeatedTest(5)` concurrency races (`pg_locks` waiters >= 2), `DRG-623` `UNSET`/`MISMATCH`, `#749` hold, cross-tenant guards |
| `DocumentApplyNullStartReplayIntegrationTest` | 2 | 2 | 0 / 0 / 0 | 2.487 s | Null start date persistence & deterministic replay on Postgres 16 |
| `AssetChangeOutboxAndReplayIntegrationTest` | 2 | 2 | 0 / 0 / 0 | 2.174 s | Asset change outbox + completed replay under active `#749` hold without duplicate asset outbox rows |
| **Subtotal** | **36** | **36** | **0 / 0 / 0** | **23.792 s** | |

**Grand Total Executed Live:** **163 / 163 PASS** (127 unit + 36 PostgreSQL 16 Testcontainers IT; 0 failures, 0 errors, 0 skipped).

---

## 2. Acceptance Criteria Traceability Matrix (`AC-S4-1` through `AC-S4-10`)

Authoritative sources: `docs/renewals-amendments/amendment-first-slice-requirements-and-acceptance.md:74-85` (`AC-S4-1..AC-S4-9`) and Linear `DRG-582` / `docs/renewals-amendments/prereq/specs/apply-authorization.md:5` / `docs/renewals-amendments/prereq/story-drg-582-s4-document-apply-decision-brief.md:28,70,108` (`AC-S4-10`).

*(Runtime hold qualifier: under default production wiring, `AssetLifecycleReadiness.isReady()` returns `false`, so live asset-mutating apply calls return `503 ASSET_LIFECYCLE_HOLD`. "PROVEN (held at runtime)" denotes full code + test proof with readiness stubbed `true` while runtime remains intentionally gated by `#749` and `DRG-625`.)*

| AC | Requirement Summary | Production Code (`file:line`) | Executed Test Proof | Verdict |
|---|---|---|---|---|
| **AC-S4-1** | EXECUTED document with units for subscriptions A & B writes both rate periods and transitions document to `APPLIED`. | `DocumentApplyOrchestrator.java:154-201,443-545,652-672`; `DocumentApplyPeriods.java:57-76,127-155`; `JdbcDocumentApplyGateway.java:164-170` | `DocumentApplyOrchestratorTest#twoUnitsApplied`; `DocumentApplyIntegrationTest#twoUnitsApplied` (Postgres 16) | **PROVEN** (held at runtime by `#749`/`DRG-625`) |
| **AC-S4-2** | Duplicate apply message is a no-op (V13); same key with different digest is rejected and audited. | `DocumentApplyOrchestrator.java:126-144,164-186,264-295,331-424,468-499,577-612`; `DocumentApplyDigest.java:17-31`; `V1_12__create_document_apply_ledger.sql:17-18`; `V1_15__document_apply_replay_evidence.sql:4-11` | `DocumentApplyIdempotencyTest` (22/22); `DocumentApplyMidLoopConflictTest` (14/14); `DocumentApplyReplayEvidenceTest` (13/13); `DocumentApplyIntegrationTest` (`partialReplayPersistsAttemptDigestAndRejectsChangedAppliedUnit`, `interruptedApplyRejectsChangedCommittedUnitBeforePendingSibling`, `digestConflictIsAuditedOnTheDocumentChain`, etc.); `AssetChangeOutboxAndReplayIntegrationTest` (2/2 — completed replay works even under hold) | **PROVEN** (see non-hold edge case `DEF-582-1` in §5) |
| **AC-S4-3** | Unit 1 succeeds and unit 2 fails V3 (`observedRevision` stale) -> unit 1 stays `APPLIED` (no rollback), unit 2 `BLOCKED`, document `PARTIALLY_APPLIED`, event records cause. | `DocumentApplyOrchestrator.java:102-103` (`PROPAGATION_REQUIRES_NEW`), `:156-160,506-519,663-688`; `DocumentApplyPeriods.java:25-27,46` | `DocumentApplyPartialTest#staleSecondUnitLeavesTheFirstAppliedWithoutRollbackOrAnotherPass`; `DocumentApplyReplayEvidenceTest#ruleBlockedReplayReturnsCommittedReasonWithoutRepeatingWork`; `DocumentApplyAssetReplayTest#clearedBlockAppliesTheBlockedUnitWithoutRepeatingTheAppliedUnit` | **PROVEN** (held at runtime) |
| **AC-S4-4** | Update reducing qty 100→80 effective day `d` (contract end `e`) end-dates old period at `d-1`, opens new period `[d, e]` qty 80 with `amendment_document_line_id`. | `DocumentApplyPeriods.java:65-69,110-155` (`close`, `open`, `gateway.bindAmendmentLine`); `JdbcDocumentApplyGateway.java:164-170` | `DocumentApplyUpdateTest` (3/3: `updateFrom100To80EndsTheOldPeriodTheDayBeforeAndOpensTheNewOne`, `effectiveDateAtPeriodStartRetiresTheUnderflow`, `effectiveDateOnContractEndIsASingleDay`); `DocumentApplyOpenEndedPeriodTest#updateOpenEndedSourceAppliesAndClosesTheDayBefore` | **PROVEN** for qty/dates/line binding (held at runtime; stale `netMonthly` copy tracked as Proposed **`DRG-941`**) |
| **AC-S4-5** | Add line creates typed rate period co-termed to `e`; Remove line end-dates source period and creates no new period. | `DocumentApplyPeriods.java:63-64,70,104-106,110-155` | `DocumentApplyAddRemoveTest` (2/2: `addCoTermsToEnd`, `removeEndDatesSourceAndCreatesNone`); `DocumentApplyOpenEndedPeriodTest#removeOpenEndedSourceAppliesAndClosesTheDayBefore`; `DocumentApplyAssetReplayTest#removeAndTerminateEachEmitOneTerminationAndDoNotRepeatOnReplay` | **PROVEN** (held at runtime; null `netMonthly` on Add tracked in **`DRG-941`**) |
| **AC-S4-6** | Retired source line blocks unit (`V4`). | `DocumentApplyPeriods.java:47,89-95,157-161` (`!period.isDeleted() && !period.isRetired()`) | `DocumentApplyBlockedRulesTest#retiredSourceLine`; `DocumentApplyOpenEndedPeriodTest#retiredOpenEndedSourceStillBlocksWithV4`, `#boundedSourceThatEndedBeforeTheEffectiveDateStillBlocksWithV4` | **PROVEN** (held at runtime) |
| **AC-S4-7** | Pinned pricebook version mismatch blocks unit (`V9`). | `DocumentApplyOrchestrator.java:505-519`; `DocumentApplyPeriods.java:48,101-103` | `DocumentApplyBlockedRulesTest#pricebookPinMismatch`; `DocumentApplyReplayEvidenceTest#changedPinCannotReplayAnEarlierV9Block`; `DocumentApplyIntegrationTest#blockedReasonAndObservedPinSurviveReplayAndRejectChangedPin`, `#auditFailureRollsBackBlockReasonAndPinEvidence` | **PROVEN** for `pricebookVersion` pin (matches AC-S4-7 verbatim; `FR-15` also notes product/config pins not in `ApplyPins`) |
| **AC-S4-8** | Non-`EXECUTED` document refused. | `DocumentApplyOrchestrator.java:145-149,296-301`; `AmendmentDocumentService.java:61-63`; `AmendmentWorkflow.java:916-918`; `AmendmentStateMachine.java:89-99,125-130` | `DocumentApplyStateMachineTest#everyNonExecutedStateIsRefusedIncludingVoidSignatureAndApplyOutcomes`; `DocumentApplyAuthorizationTest.InCamRefusals#nonExecutedDocumentIsRefusedWithOneAudit` | **PROVEN** (executes before `#749` hold) |
| **AC-S4-9** | Legacy `QuoteAccepted` AMENDMENT event behaves identically when flag is off. | `AmendmentRoutingFlag.java:23,36-38,68-71`; `AmendmentRoutingDecision.java:4-6`; `QuoteAcceptedEventConsumer.java:86-107` | `DocumentApplyLegacyIsolationTest` (1/1); `QuoteAcceptedEventRoutingTest` (9/9: `r1..r7`, `legacyEventWithoutDocumentIdTakesLegacyAndInboxDedupes`, `acceptedV1FixturesTakeLegacyPath`, `tenantPresentAndListedStillTakesLegacyPath`) | **PROVEN** |
| **AC-S4-10** | Per-role apply authorization, 401/403 refusal matrix, and tenant enforcement. | `DocumentApplyController.java:28-35,43-54,65-95`; `OpenCrmSecurityAutoConfiguration.java:102` (`/internal/**` -> `ROLE_INTERNAL_INVOKE`); `DocumentApplyOrchestrator.java:112-121` (`MISSING_TID` 403 / `CROSS_TENANT` 404) | `DocumentApplyAuthorizationTest` (10/10: `ChainRefusals` 5 + `InCamRefusals` 5) | **PARTIAL / HELD** — Option A (`Internal.Invoke` only, anonymous 401, non-internal 403, missing `tid` 403, cross-tenant 404) proven. Person-role allow list (Option B/C) awaits **`DRG-628`** & **`DRG-625`**. *(Minor test note: item 10 in `specs/apply-authorization.md:100-102` — user JWT carrying `Internal.Invoke` — has no unit test yet.)* |

---

## 3. Related Ticket Traceability (`DRG-621`–`DRG-628` and `DRG-941`)

| Ticket | Scope | State at `009307cf` | Production Code (`file:line`) | Live Executed Test Proof | Governance / Open Items |
|---|---|---|---|---|---|
| **DRG-621** | Mid-loop `DIGEST_CONFLICT`, `V1_15` replay evidence, partial HTTP 200 vs zero-applied HTTP 409 | **LANDED & VERIFIED** (#688/#718/#722) | `DocumentApplyOrchestrator.java:134-144,160-186,207-219,374-424,577-606`; `DocumentApplyController.java:52-63,121-130`; `V1_15__document_apply_replay_evidence.sql:4-11` | `DocumentApplyMidLoopConflictTest` (14/14 PASS); `DocumentApplyReplayEvidenceTest` (13/13 PASS); `DocumentApplyIntegrationTest` mid-loop & replay ITs (PASS) | Residual spec reconciliation items (`OI-718-*`, `OI-741-*`, `OI-722-*`, `OI-737-*`, `OI-749-*`, `OI-rule5-zero`) remain `Proposed` in `specs/partial-apply.md:110-121`. |
| **DRG-622** | Real PostgreSQL `pg_advisory_xact_lock` & OSIV concurrency races | **LANDED & VERIFIED** (#722 IT) | `JdbcDocumentApplyGateway.java:28-35,172-176` (`pg_advisory_xact_lock` over SHA-256 64-bit key); `DocumentApplyOrchestrator.java:222-226` (`lockAndRefresh` + `entityManager.clear()`) | `DocumentApplyIntegrationTest` (`concurrentIdenticalAttemptsSerializeAndReplayWithoutDuplicateEffects` `@RepeatedTest(5)` asserting `pg_locks` waiters >= 2; `requestBoundPersistenceContextRefreshesPreloadedDocumentAndUnitsAfterAnotherCommit`; `concurrentHttpRequestsUseFreshLockedStateUnderOpenEntityManagerInView` `@RepeatedTest(5)`; `httpRequestRefreshesEntitiesPreloadedBeforeConcurrentHttpCommit`; `subscriptionRelinkCommittedWhileApplyWaitsIsRecheckedUnderRowLock`) — **32/32 PASS on Postgres 16** | Brief `story-drg-622-s4-concurrency-decision-brief.md:108-123` (`OQ-622-1..11`, `OQ-622-IMPL`) remains `Proposed` / Linear Backlog for formal owner DoD closure. |
| **DRG-623** | `TARGET_CONTRACT_UNSET` distinct from `TARGET_CONTRACT_MISMATCH` & missing subscription `V3` | **LANDED & VERIFIED** (#827 / `2a27199e`) | `TargetContractMembership.java:7-14`; `DocumentApplyGateway.java:22-35`; `JdbcDocumentApplyGateway.java:52-136` (`FOR SHARE OF c`); `DocumentApplyOrchestrator.java:506-508,552-571`; `DocumentApplyPeriods.java:39-45` | `DocumentApplyTargetContractMembershipTest` (6/6 PASS); `DocumentApplyTenantGuardTest` (3/3 PASS); `DocumentApplyCustomerAccountGuardTest` (2/2 PASS); `DocumentApplyIntegrationTest` (`missingContractLinkIsBlockedWithUnsetAuditAndReplay`, `sameTenantWrongContractIsBlockedWithMismatchAuditAndReplay`, `failedBlockedAuditRollsBackTheUnitAndTargetWrites`, `executedDocumentMustNotMutateSubscriptionLinkedToAnotherTenantsContract`, `documentContractWhoseTenantChangesCannotAuthorizeTargets`) — PASS | Option A Accepted 2026-10-29; residual brief `story-drg-623` was authored pre-#827 merge and still lists `Proposed OQ-623-*`. |
| **DRG-624** | Null `effectiveEndDate` open-ended period coverage (fixes NPE) | **LANDED & VERIFIED** (#686) | `DocumentApplyPeriods.java:162-171` (`effectiveEnd == null \|\| !effectiveEnd.isBefore(effectiveFrom)`) | `DocumentApplyOpenEndedPeriodTest` (6/6 PASS: Update, Remove, past sold end, underflow retire, retired V4, bounded pre-effective V4) | `specs/lifecycle-intents.md:80,91` retains pre-merge "to re-verify at DRG-624 merge" wording. *(No Postgres IT because `V1_6:24` declares `effective_end_date DATE NOT NULL`.)* |
| **DRG-625** | S4 apply endpoint & tenant routing enablement owner gate | **HELD / NO-GO** | `AssetLifecycleReadiness.java:10-15` (`false`); `AmendmentRoutingFlag.java:23,36-38` (empty/OFF); off `gateway-service` | `AssetLifecycleApplyHoldTest` (12/12 PASS); `QuoteAcceptedEventRoutingTest` (9/9 PASS) | `story-drg-625-s4-enablement-decision-brief.md:104-121` (`OQ-625-1..13`, `OQ-625-IMPL`); Linear Backlog. |
| **DRG-626** | Consumer hook for S6 amendment events | **PROPOSED / BLOCKED** (zero code) | `QuoteAcceptedEventConsumer.java:86-107` always routes `LEGACY` and throws `"document path is not built"` otherwise | `QuoteAcceptedEventRoutingTest` (9/9 PASS) | `docs/plans/drg-626-amendment-event-consumer-hook.md:44-82` (Forks A–F open). |
| **DRG-627** | Blocked-unit recovery tooling | **PROPOSED / NO-GO** (zero code) | No recovery/retry endpoint exists in `DocumentApplyOrchestrator` | `DocumentApplyPartialTest.java:58-59` asserts `DocumentApplyOrchestrator.java` contains no `"retry"` | `story-drg-627-blocked-unit-recovery-contract.md:59-68,85-97` (6 Hard Refusals, `OQ1..OQ9`). |
| **DRG-628** | Per-role apply authorization (`AC-S4-10`) | **PROPOSED / HELD** | `DocumentApplyController.java:32-54` (no `@PreAuthorize`/`@Secured`); `/internal/**` keeps `Internal.Invoke` only | `DocumentApplyAuthorizationTest` (10/10 PASS); `DocumentApplyLegacyIsolationTest.java:37-38` | `specs/apply-authorization.md:195-205` (Options A/B/C; proposed default A until DRG-625 then B). |
| **DRG-941** | Expected `netMonthly` on document-applied Add/Update/Upgrade/Swap | **PROPOSED / HELD** (#1209) | `DocumentApplyPeriods.java:132-149` copies `source.getNetMonthly()` unchanged (stale on qty change, `null` on Add) | Existing `DocumentApplyUpdateTest` / `DocumentApplyAddRemoveTest` pass with current copy semantics | `story-drg-941-netmonthly-decision-brief.md:5,186-198` (Options a/b/c, `OQ-941-1..8`; untouched per `DEC-005` / `OD-W03-1`). |

---

## 4. Standing Holds Verification (`DEC-005` Gate W3.0 & W3.1)

Verified directly in tree at `009307cfc3eb131e7d037d8583bcd6dac8e70d89`:

| Standing Hold / Invariant | Exact Location (`file:line`) | Verified State | Status |
|---|---|---|---|
| `AssetLifecycleReadiness.isReady()` | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/AssetLifecycleReadiness.java:10-15`; enforced in `DocumentApplyOrchestrator.java:150-152,161-163,180-182,297-299,305-328,384-386,452-455` and `AssetLifecycleDueJob.java:49-51` | Hardcoded `return false;` (no runtime override); returns HTTP `503 ASSET_LIFECYCLE_HOLD` (`AssetLifecycleApplyHoldTest` 12/12 PASS, `DocumentApplyWiringContextTest` 1/1 PASS) | **INTACT** |
| `opencrm.amendment.routing.document-path-tenants` | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/event/AmendmentRoutingFlag.java:23,36-38,68-71`; `AmendmentRoutingDecision.java:4-6`; `application.yml:1-94` | Property absent from `application.yml`; defaults empty (`List.of()`); `decide()` returns sole enum `LEGACY`; `QuoteAcceptedEventConsumer.java:86-107` throws if non-`LEGACY` | **INTACT** |
| `opencrm.assets.legacy-acceptance-write-enabled` | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/asset/AssetActivation.java:20`; `EffectiveAssetActivation.java:53`; `application.yml:1-94` | Absent from `application.yml`; defaults `false` (`@ConditionalOnProperty(..., havingValue = "true")` without `matchIfMissing`) | **INTACT** |
| `opencrm.assets.effective-activation.enabled` | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/asset/EffectiveAssetActivationJob.java:11`; `application.yml:1-94` | Absent from `application.yml`; defaults `false` (scheduled job disabled) | **INTACT** |
| S4 apply endpoint routing & security | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/controller/DocumentApplyController.java:35,43`; `backend/libs/security/src/main/java/com/opencrm/security/web/OpenCrmSecurityAutoConfiguration.java:102`; `backend/services/gateway-service/src/main/resources/application.yml:279-300,699-719` | `POST /internal/v1/amendments/{amendmentId}:apply` requires `ROLE_INTERNAL_INVOKE` (`/internal/**`); zero `gateway-service` routes match `/internal/**` or `amendments`/`:apply` | **INTACT** |
| Legacy `applied_quote_acceptances` table isolation | `V1_12__create_document_apply_ledger.sql:7-24`; `V1_15__document_apply_replay_evidence.sql:4-11`; `com/opencrm/contract/documents/apply/**` | Untouched by S4 migrations and code (`DocumentApplyLedgerMigrationTest` 1/1 PASS, `DocumentApplyLegacyIsolationTest` 1/1 PASS) | **INTACT** |
| Existing CAM Flyway migrations (`V1_1`–`V1_28`) | `backend/services/contract-asset-management/src/main/resources/db/migration/` | Untouched (`V1_1`–`V1_28` applied cleanly in Testcontainers PostgreSQL 16) | **INTACT** |

---

## 5. Confirmed Non-Hold Defects & Audit Observations

### Confirmed Non-Hold Edge-Case Defect (1 — Low/Medium Severity; Candidate for Optional Wave 04 Surgical Fix)

#### `DEF-582-1` — Unlocked OSIV Read & Crash-Resume Divergence in `DocumentApplyOrchestrator.anyApplied`
- **Exact Locations:**
  - `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/DocumentApplyOrchestrator.java:172-175`
  - `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/DocumentApplyOrchestrator.java:426-428`
- **Verified Root Cause:**
  1. **Unlocked / OSIV persistence-context read (`:426-428`):** When unit `k` throws `DIGEST_CONFLICT` inside `applyUnit(...)`, line `172` evaluates `if (!changed && !anyApplied(document))` outside any `unitTransaction.execute(...)` / `lockAndRefresh(...)` block. `anyApplied(document)` calls `orderedUnits(document)` directly against the outer request-bound Hibernate session (`spring.jpa.open-in-view=true` default in CAM) without acquiring `pg_advisory_xact_lock` or calling `entityManager.clear()`. Under OSIV concurrency (DRG-622), if a sibling request committed unit 1 `APPLIED` after this request's preflight populated the persistence context, `anyApplied(document)` can read stale `PENDING` status and erroneously throw HTTP 409 `DIGEST_CONFLICT` instead of entering `blockDigestConflict(...)` (which runs under `lockAndRefresh`).
  2. **Crash-resume divergence after a `BLOCKED` unit (`:172`, `:427`):** In a single pass where unit 1 commits `BLOCKED` (e.g., `V3`) and unit 2 encounters a conflicting ledger row (`DIGEST_CONFLICT`), `changed` is `true`, so unit 2 enters `blockDigestConflict(...)` → `BLOCKED` (`DIGEST_CONFLICT`) and finalizes the document as `APPLY_BLOCKED` (HTTP 200). However, if the process crashes after unit 1 commits `BLOCKED` (document still `EXECUTED`) and a retry resumes: unit 1 replays as unchanged (`changed == false`) and `anyApplied(document)` checks only `ApplicationUnitStatus.APPLIED` (returning `false`), so line `172` throws HTTP 409 and leaves the document stuck in `EXECUTED` with unit 1 `BLOCKED` and unit 2 `PENDING`.
- **Proposed Wave 04 Minimal Fix (Non-Hold, Optional — Requires `arch`/`dec` Disposition):**
  - Move the pre-conflict committed-unit check inside a locked `REQUIRES_NEW` transaction calling `lockAndRefresh(document.getId())` (or evaluate it inside `blockDigestConflict` under `lockAndRefresh`), and confirm with `dec` whether committed `BLOCKED` units count alongside `APPLIED` units for crash-resume parity with single-pass execution.
  - Pair with 2 regression tests: (a) unit test for crash-resumed `[BLOCKED, DIGEST_CONFLICT]` in `DocumentApplyMidLoopConflictTest`, and (b) OSIV concurrency IT in `DocumentApplyIntegrationTest`.

### Non-Blocking Hygiene & Documentation Observations (Informational Only — Not Wave 04 Blockers)
1. **`DRG-941` (`netMonthly` stale copy / null on Add):** Explicitly tracked in `story-drg-941-netmonthly-decision-brief.md` (`Status: Proposed`, awaiting owner decision `OQ-941-1..8`); untouched per `DEC-005` / `OD-W03-1`.
2. **`DocumentApplyController.java:18`:** Unused import `org.springframework.web.bind.annotation.RequestHeader`.
3. **`DocumentApplyOrchestrator.java:452-460`:** Minor redundant `orderedUnits(document)` query inside `applyUnit` (passes `stale.getTargetRef()` to `gateway.lockSubscription` at `:456` before reading refreshed `unit` at `:457`; safe under executed-document immutability).
4. **`DocumentApplyAuthorizationTest.java`:** Covers Option A matrix items 1–9 from `specs/apply-authorization.md:91-99`, omitting item 10 (`:100-102`, user JWT carrying `Internal.Invoke`).
5. **Pre-merge stale snapshot text in Nov-6 briefs:** `story-drg-582`, `story-drg-622`, `story-drg-623`, `story-drg-625`, and `specs/lifecycle-intents.md:80,91` still reference `V1_15` as CAM's latest migration and `DRG-623`/`DRG-624` as unmerged; at `009307cf`, both `DRG-623` and `DRG-624` are merged and CAM migrations span `V1_1`–`V1_28`.

---

## 6. Known Gaps / Scope Disclosures (`DEC-005` Gate W3.3)

1. Only the targeted CAM S4 and routing unit tests (**127/127 PASS**) and S4 PostgreSQL 16 Testcontainers integration tests (**36/36 PASS**) were executed in `W03.1` (all under `SPRING_PROFILES_ACTIVE=test`). Full repository `scripts/ci/backend-unit.sh`, `scripts/ci/frontend.sh`, and browser UAT scripts were out of scope for this read-only audit.
2. GitNexus `.gitnexus/` is absent in this isolated worktree; zero production code was edited, and all call paths/references were verified directly via `rg` and source inspection.
3. No standing holds were lifted and no S4/enablement code was modified (`OD-W03-1` Option A). Linear `DRG-582` remains owner-gated on `OQ-582-1..13`, `DRG-625`, `DRG-628`, and `DRG-941`.
