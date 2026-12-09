# Loop 5 S4 Hygiene Verification Report (`DRG-622` & `DRG-623`)

- **Date:** 2026-12-08
- **Base Integration SHA:** `c78e6def` (`c78e6defecd62bdcb6273a85c35187ea90b61857`, `factory/20261207-123040/integration`, byte-identical to Loop 4 `PR #1347` `618057b3` on `origin/main` `1e427f9a`)
- **Governance:** Owner `drg` explicit Loop 5 confirmation (`"proceed i confirm"`, `2026-12-08 21:19 UTC` / `16:19 EST`) & `DEC-026` (Loop 5 / Wave 25 Task `W25.2`, strictly docs-only)
- **Scope:**
  1. Non-destructive additive `DEC-026` owner sign-off headers prepended to `docs/renewals-amendments/prereq/story-drg-622-s4-concurrency-decision-brief.md` (adopting Recommended `OQ-622-1..11` & `OQ-622-IMPL`) and `docs/renewals-amendments/prereq/story-drg-623-s4-lookup-decision-brief.md` (adopting Recommended `OQ-623-1..13` & `OQ-623-IMPL`, preserving **Accepted Option A**), leaving every historical Proposal line verbatim beneath.
  2. Fresh verification on `c78e6def` of CAM S4 unit tests (`DocumentApplyIdempotencyTest`, `DocumentApplyBlockedRulesTest`, `DocumentApplyPartialTest`) and real Docker PostgreSQL 16.16 `DocumentApplyIntegrationTest` (`32/32 PASS`) with **zero** Java, TypeScript, SQL, YAML, or script edits.
  3. Standing runtime holds audit confirming S4 enablement (`DRG-625`), `DRG-660` lineage backfill (`NO-GO`), `#749` `AssetLifecycleReadiness` default `false`, dual-read/ramp/Jev/NgRx holds, `DocumentApplyOrchestrator.java`, and Flyway (`0` migrations) remain 100% untouched.
- **Base-SHA Honesty:** Every `path:line` citation below is programmatically verified against `c78e6def` (`0` errors), with **zero** citations to in-flight sibling `W25.1` (`DRG-627`) or `W25.3` (`DRG-633`/`DRG-634`) files.

---

## 1. Per-Issue Verification Matrix (`DRG-622` & `DRG-623` on `c78e6def`)

| Issue | Domain / Service | Loop 5 Disposition (`DEC-026`) | Status | Verified Code & Migration Evidence (`path:line` on `c78e6def`) | Fresh Executed Proof (`W25.2`) |
|---|---|---|---|---|---|
| **`DRG-622`** | S4 concurrency & OEIV race coverage (`contract-asset-management`) | **Verify-only + Owner Sign-Off** (`OQ-622-1..11` & `OQ-622-IMPL` adopted; `#722` PostgreSQL 16 IT paired with fast unit mock; green IT != S4 enablement) | **VERIFIED** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/DocumentApplyOrchestrator.java:239,488`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/DocumentApplyGateway.java:11,13`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/JdbcDocumentApplyGateway.java:28-35,188-192`; `backend/services/contract-asset-management/src/main/resources/db/migration/V1_15__document_apply_replay_evidence.sql:1-15`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyIdempotencyTest.java:78-110`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyPartialTest.java:59`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyIntegrationTest.java:421-530,694-719` | `DocumentApplyIdempotencyTest` (**22/22 PASS**, incl. `concurrentApplySerializesOnTheAdvisoryLock` `20/20`) + `DocumentApplyPartialTest` (**1/1 PASS**) + Docker PG16 `DocumentApplyIntegrationTest` (**13/13** across all 5 concurrency/OEIV/relink methods inside **32/32 PASS**) |
| **`DRG-623`** | S4 fail-closed subscription contract ownership / `TARGET_CONTRACT_UNSET` (`contract-asset-management`) | **Verify-only + Owner Sign-Off** (`OQ-623-1..13` & `OQ-623-IMPL` adopted; **Accepted Option A** exact `subscriptions.contract_id == amendment_documents.contract_id` preserved without inference; `DRG-660` remains `NO-GO`) | **VERIFIED** | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/TargetContractMembership.java:1-14`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/DocumentApplyGateway.java:23`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/JdbcDocumentApplyGateway.java:52-77`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/DocumentApplyOrchestrator.java:581-605`; `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/DocumentApplyPeriods.java:45-46`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyBlockedRulesTest.java:1-63`; `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyIntegrationTest.java:618-666,722-746` | `DocumentApplyBlockedRulesTest` (**2/2 PASS**) + Docker PG16 `DocumentApplyIntegrationTest` (**5/5** across all 5 membership/unset/audit-rollback methods inside **32/32 PASS**) |

---

## 2. `DRG-622` Concurrency, Advisory Lock & OEIV Verification Evidence (`c78e6def`)

- **Advisory lock implementation:** `DocumentApplyOrchestrator` acquires transaction-scoped document and subscription advisory locks via `DocumentApplyGateway.lockDocument` (`DocumentApplyOrchestrator.java:239`) and `DocumentApplyGateway.lockSubscription` (`DocumentApplyOrchestrator.java:488`), backed by PostgreSQL `SELECT pg_advisory_xact_lock(?)` in `JdbcDocumentApplyGateway.java:28-35,188-192` using SHA-256 derived keys.
- **No retry loop in orchestrator:** `DocumentApplyPartialTest.java:59` (`assertThat(source).doesNotContain("retry")`) remains intact (**1/1 PASS**); `DocumentApplyOrchestrator.java` has zero edits.
- **Fast unit mock retained (`OQ-622-3`):** `DocumentApplyIdempotencyTest.concurrentApplySerializesOnTheAdvisoryLock` (`DocumentApplyIdempotencyTest.java:78-110`, `@RepeatedTest(20)`) passed **20/20** (`22/22` total for the class, 0.139 s) without starting Docker.
- **Real PostgreSQL 16.16 concurrency & OEIV methods in `DocumentApplyIntegrationTest` (`32/32 PASS`):**

| Method (`DocumentApplyIntegrationTest.java`) | Exact `path:line` on `c78e6def` | What It Proves on Real PostgreSQL 16 | Fresh Pass Count |
|---|---|---|---|
| `concurrentIdenticalAttemptsSerializeAndReplayWithoutDuplicateEffects` (`@RepeatedTest(5)`) | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyIntegrationTest.java:421-459` | Real `pg_locks` advisory waiter contention (`count(*) >= 2` at `:448-449`), single apply + idempotent replay, zero duplicate ledger/rate/event writes | **5/5 PASS** |
| `concurrentHttpRequestsUseFreshLockedStateUnderOpenEntityManagerInView` (`@RepeatedTest(5)`) | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyIntegrationTest.java:487-512` | Dual concurrent MockMvc HTTP apply requests under OpenEntityManagerInView refresh locked state cleanly without stale JPA entity collisions | **5/5 PASS** |
| `requestBoundPersistenceContextRefreshesPreloadedDocumentAndUnitsAfterAnotherCommit` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyIntegrationTest.java:462-485` | Request-bound persistence context clears/reloads preloaded document & unit state after a concurrent commit | **1/1 PASS** |
| `httpRequestRefreshesEntitiesPreloadedBeforeConcurrentHttpCommit` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyIntegrationTest.java:515-530` | HTTP request that preloaded entities before a concurrent HTTP commit observes fresh locked state | **1/1 PASS** |
| `subscriptionRelinkCommittedWhileApplyWaitsIsRecheckedUnderRowLock` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyIntegrationTest.java:694-719` | Concurrent subscription relink committed while apply waits on lock is re-evaluated under row lock before mutation | **1/1 PASS** |

---

## 3. `DRG-623` Accepted Option A Membership & `TARGET_CONTRACT_UNSET` Evidence (`c78e6def`)

- **Accepted Option A implementation (exact contract equality, zero inference):**
  - `TargetContractMembership.java:7-14` defines `MATCHED`, `UNSET` (subscription exists with null `contract_id`), and `MISMATCH` (wrong contract, wrong tenant, or unadmitted row).
  - `JdbcDocumentApplyGateway.targetContractMembership` (`JdbcDocumentApplyGateway.java:52-77`) reads `subscriptions.contract_id` first (`:57-60`), returns `UNSET` when `linkedContractId == null` (`:65-67`), returns `MISMATCH` when `!linkedContractId.equals(contractId)` (`:68-70`), and takes `FOR SHARE OF c` on `contracts` verifying `(c.id = ? AND c.tenant_id = ?)` (`:71-76`).
  - `DocumentApplyOrchestrator.membershipBlock` (`DocumentApplyOrchestrator.java:586-605`) maps `UNSET -> "TARGET_CONTRACT_UNSET"` (`:602`) and `MISMATCH -> "TARGET_CONTRACT_MISMATCH"` (`:603`) without ever inferring a contract from an asset or another chain.
  - `DocumentApplyPeriods.java:45-46` provides distinct human-readable block details for `"TARGET_CONTRACT_UNSET"` and `"TARGET_CONTRACT_MISMATCH"`.
- **Real PostgreSQL 16.16 membership & fail-closed audit methods in `DocumentApplyIntegrationTest` (`32/32 PASS`):**

| Method (`DocumentApplyIntegrationTest.java`) | Exact `path:line` on `c78e6def` | What It Proves on Real PostgreSQL 16 | Fresh Pass Count |
|---|---|---|---|
| `missingContractLinkIsBlockedWithUnsetAuditAndReplay` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyIntegrationTest.java:657-666` | Null `subscriptions.contract_id` blocks unit with `TARGET_CONTRACT_UNSET`, persists audit & replays cleanly with zero target mutation | **1/1 PASS** |
| `sameTenantWrongContractIsBlockedWithMismatchAuditAndReplay` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyIntegrationTest.java:645-654` | Subscription linked to a different same-tenant contract blocks unit with `TARGET_CONTRACT_MISMATCH` and replays cleanly | **1/1 PASS** |
| `executedDocumentMustNotMutateSubscriptionLinkedToAnotherTenantsContract` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyIntegrationTest.java:618-632` | Cross-tenant contract linkage is refused without mutating the target subscription | **1/1 PASS** |
| `documentContractWhoseTenantChangesCannotAuthorizeTargets` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyIntegrationTest.java:635-642` | Contract whose `tenant_id` diverges from the document tenant cannot authorize apply under `FOR SHARE` check | **1/1 PASS** |
| `failedBlockedAuditRollsBackTheUnitAndTargetWrites` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyIntegrationTest.java:722-746` | DB trigger failure on `TARGET_CONTRACT_UNSET` audit insert rolls back unit and target writes atomically (`0` partial state) | **1/1 PASS** |

---

## 4. Fresh Executed Maven Verification Results (`W25.2` on `c78e6def`)

All commands executed fresh on `c78e6def` with `SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25`. **`mvnw install` was NOT executed.**

| # | Scope | Exact Command | Result | Observed Surefire Counts |
|---|---|---|---|---|
| 1 | CAM S4 unit tests (`DRG-622` & `DRG-623`) | `cd backend && SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B -Punit-tests test -pl services/contract-asset-management -Dtest='DocumentApplyIdempotencyTest,DocumentApplyBlockedRulesTest,DocumentApplyPartialTest'` | **PASS** | **25/25** (`DocumentApplyIdempotencyTest` `22/22` [incl. `concurrentApplySerializesOnTheAdvisoryLock` `20/20`, `digestConflictIsRejectedAndAudited` `1/1`, `repeatIsANoOp` `1/1`], `DocumentApplyBlockedRulesTest` `2/2` [`pricebookPinMismatch` `1/1`, `retiredSourceLine` `1/1`], `DocumentApplyPartialTest` `1/1`; `0` fail, `0` err, `0` skip, 10.00 s) |
| 2 | CAM S4 Docker PostgreSQL 16.16 IT (`DRG-622` & `DRG-623`) | `cd backend && SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B test -pl services/contract-asset-management -Dgroups=integration -DexcludedGroups='' -Dtest='DocumentApplyIntegrationTest'` | **PASS** | **32/32** (`postgres:16-alpine`, `0` fail, `0` err, `0` skip, 39.51 s test / 41.44 s build — includes all 5 `DRG-622` concurrency/OEIV/relink methods `13/13` and all 5 `DRG-623` membership/unset/rollback methods `5/5`, plus 14 additional S4 hold/replay/recovery IT methods) |

---

## 5. Decision Brief Owner Sign-Off Inventory (`DEC-026`)

| Issue | Brief Path (`path:line` of prepended `DEC-026` sign-off block) | Adopted Defaults & Preserved Constraints |
|---|---|---|
| `DRG-622` | `docs/renewals-amendments/prereq/story-drg-622-s4-concurrency-decision-brief.md:1-12` | Recommended `OQ-622-1..11` & `OQ-622-IMPL` adopted by `drg` (`2026-12-08 21:19 UTC` / `16:19 EST`); green IT remains quality evidence only (not `DRG-625` enablement); `0` Flyway migrations |
| `DRG-623` | `docs/renewals-amendments/prereq/story-drg-623-s4-lookup-decision-brief.md:1-12` | Recommended `OQ-623-1..13` & `OQ-623-IMPL` adopted by `drg` (`2026-12-08 21:19 UTC` / `16:19 EST`); **Accepted Option A** exact `subscriptions.contract_id` equality preserved; `DRG-660` lineage backfill remains `NO-GO`; `0` Flyway migrations |

---

## 6. Standing Runtime Holds & Zero-Tolerance Guardrails Audit (`c78e6def`)

| Hold / Guardrail | Verified Config / Code Evidence (`path:line` on `c78e6def`) | Status |
|---|---|---|
| S4 apply rollout gate (`DRG-625`) & tenant routing | `backend/services/contract-asset-management/src/main/resources/application.yml:86-90` (`OPENCRM_AMENDMENT_S4_ENABLED:false`, `OPENCRM_AMENDMENT_DOCUMENT_PATH_TENANTS:` empty) | **HELD / DEFAULT-OFF** |
| `#749` `AssetLifecycleReadiness` fail-closed default | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/apply/AssetLifecycleReadiness.java:36-62` (`s4Enabled` defaults `false`; `isReadyForTenant` returns `false` when disabled or tenant list empty) | **HELD / FALSE** |
| Dual-read (`ADR-005`) | `backend/services/quote-service/src/main/resources/application.yml:94-95` (`APPROVALS_LEGACY_LOCAL_READ:true`) | **HELD / UNTOUCHED** |
| Jev advisory flags (`ADR-015`) | `backend/services/quote-service/src/main/resources/application.yml:107-109` (`JEV_ENABLED:false`, `JEV_TRANSPORT:noop`) | **HELD / DEFAULT-OFF** |
| Ramp & ACV formula (`ADR-023`) | `backend/services/pricing-service/src/main/resources/application.yml:108-113` (`acv-version: legacy`, `ramp.enabled: false`) | **HELD / DEFAULT-OFF** |
| `DRG-660` lineage backfill | Preserved as tracking-only `NO-GO` in `docs/renewals-amendments/prereq/story-drg-623-s4-lookup-decision-brief.md:1-12,31` | **NO-GO / UNTOUCHED** |
| `DocumentApplyOrchestrator.java` & Flyway | Strictly docs-only diff in `W25.2`: `0` Java/TS/SQL/YAML/script files modified, `0` Flyway migrations added | **UNTOUCHED** |

---

## 7. Honest Disclosures
- **GitNexus (`GITNEXUS_ABSENT`):** `.gitnexus/` is not present in the isolated worker worktree (`/home/nimo/worktrees/factory-live/open-crm-cpq/20261207-123040/w02`). No code symbols were edited (`W25.2` is strictly docs-only).
- **Green IT != S4 Product Enablement:** Fresh `32/32 PASS` execution of `DocumentApplyIntegrationTest` on Docker PostgreSQL 16.16 is quality/hygiene evidence for `DRG-622` and `DRG-623` only; `DRG-625` S4 apply enablement, `#749` `AssetLifecycleReadiness`, and `DRG-660` lineage backfill remain strictly held/off.
- **Wave 25 Disjointness:** Sibling Wave 25 work (`W25.1` `DRG-627` recovery tooling and `W25.3` `DRG-633`/`DRG-634` ramp residual verification) is not cited here and will be integrated at the Wave 26 combined closure gate.
- **Host Process Hygiene:** `127.0.0.1:8081` was left untouched; `mvnw install` was not executed.
