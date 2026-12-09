# DRG-1014 — Docker PostgreSQL 16 Integration Baseline Verification (Base `42e97690`)

- **Date:** 2026-12-09
- **Base Commit Verified:** `42e97690` (`42e97690e610d0323a22cac2545477619c612ce8`, `origin/main`)
- **Governance:** Sprint 2 Loop 1 — Wave 27 Task `W27.3` (`DEC-028`)
- **Outcome:** **6/6 target Docker PostgreSQL 16.16 integration test classes PASSED (25/25 tests, 0 failures, 0 errors, 0 skipped)** directly on `42e97690` with **zero** test or production code edits required.

---

## 1. Per-Class Docker PostgreSQL 16 Verification Matrix (`42e97690`)

All commands executed fresh on `42e97690` with `JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25`, `SPRING_PROFILES_ACTIVE=test`, and `-Dgroups=integration -DexcludedGroups=''` against real Testcontainers `postgres:16-alpine` (PostgreSQL `16.16`). **`mvnw install` was NOT executed.**

| # | Module | Integration Test Class (`path:line` on `42e97690`) | Passed | Test Time | Key Verified Behaviors & Flyway Pinning |
|---|---|---|---:|---:|---|
| 1 | `configuration-engine` | `backend/services/configuration-engine/src/test/java/com/opencrm/configuration/ServiceSchemaIsolationIntegrationTest.java:33-36,103-199` | **3/3** | `40.29 s` | Default service schema isolation across all 41 CAM migrations (`v1.40`), legacy `public` schema preservation (`:159`), and fail-closed non-empty schema without Flyway history (`:186`) |
| 2 | `contract-asset-management` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/asset/AssetLifecycleScheduleIntegrationTest.java:45-59,79-297` | **10/10** | `2.82 s` | Latest migration (`V1_40`) idempotency (`:80`), partial/schedule indexes (`:126`), Hibernate `ddl-auto=validate` round-trip (`:141`), concurrent dedupe (`:157`), disjoint `SKIP LOCKED` runners (`:184`), ordering & per-line failure isolation (`:223-256`), CHECK constraints (`:283`), and inert due job while `#749` `AssetLifecycleReadiness` is `false` (`:297`) |
| 3 | `contract-asset-management` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/ContractDocumentsSchemaIntegrationTest.java:75-89,108-365` | **7/7** | `4.07 s` | `acS11` schema/nullability/uniqueness across `V1_7..V1_40` (`:109`), `acS12` `V1_6 -> latest` migration compatibility (`:186-192`), `acS13` single executed revision (`:250`), `acS14` duplicate `amendment_seq` (`:262`), `acS15` `cam_app` + append-only trigger (`:275`), frozen revision guard (`:306`), and JPA graph round-trip (`:365`) |
| 4 | `contract-asset-management` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/renewal/RenewalOpportunityMigrationIntegrationTest.java:24-43` | **1/1** | `32.48 s` | Flyway `V1_29` migrate -> manual non-`CASCADE` rollback -> clean re-migrate pinned with `.target("1.29")` (`:43`) |
| 5 | `contract-asset-management` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/persistence/CapacityTrueUpScenario2IntegrationTest.java:66-80,131-133,338-401` | **2/2** | `2.98 s` | Scenario 2 end-to-end 9-month ingestion, zero-write preview & Admin `V1_32` persistence + BC-20 audit (`:133`), and `V1_32` non-`CASCADE` rollback/re-migrate pinned with `.target("1.32")` (`:360,401`) |
| 6 | `contract-asset-management` | `backend/services/contract-asset-management/src/test/java/com/opencrm/contract/maintenance/PerpetualMaintenanceIntegrationTest.java:67-81,110-112,298-355` | **2/2** | `7.47 s` | Perpetual/maintenance linkage API, RN5 guard, cross-tenant `404`, PostgreSQL CHECK/trigger `SQLSTATE 23514` (`:112,379`), and `V1_33` non-`CASCADE` rollback/re-migrate pinned with `.target("1.33")` (`:320,355`) |
| **Total** | **2 services** | **6 Docker PostgreSQL 16 IT classes** | **25/25** | **`104.78 s` total Maven** | **0 failures, 0 errors, 0 skipped; 0 edits required on `42e97690`** |

---

## 2. Exact Executed Commands & Raw Outcomes (`42e97690`)

| # | Exact Command | Exit Code | Maven Summary |
|---|---|---:|---|
| 1 | `cd backend && SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B test -pl services/configuration-engine -Dgroups=integration -DexcludedGroups='' -Dtest='ServiceSchemaIsolationIntegrationTest'` | **`0`** | `Tests run: 3, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`, `46.45 s`) |
| 2 | `cd backend && SPRING_PROFILES_ACTIVE=test JAVA_HOME=/home/nimo/.local/share/jdks/temurin-25 bash ./mvnw -B test -pl services/contract-asset-management -Dgroups=integration -DexcludedGroups='' -Dtest='AssetLifecycleScheduleIntegrationTest,ContractDocumentsSchemaIntegrationTest,RenewalOpportunityMigrationIntegrationTest,CapacityTrueUpScenario2IntegrationTest,PerpetualMaintenanceIntegrationTest'` | **`0`** | `Tests run: 22, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`, `58.33 s`) |

---

## 3. Root-Cause Disposition & Honest Scope Disclosures

1. **Zero Remaining Failures on `42e97690`:** All 6 `DRG-1014` baseline ITs already pass cleanly on `42e97690` (with `.target("1.29")`, `.target("1.32")`, and `.target("1.33")` already pinned on the rollback ITs, and `ServiceSchemaIsolationIntegrationTest` + `ContractDocumentsSchemaIntegrationTest` + `AssetLifecycleScheduleIntegrationTest` aligned with CAM tip `V1_40`). Accordingly, `W27.3` made **zero** edits to any Java test or production file.
2. **Scope Boundary (Other `*IntegrationTest` Classes):** This verification executed strictly the 6 named `DRG-1014` baseline IT classes (`25/25 PASS`). Unrelated `*IntegrationTest` classes in other backend services (such as `order-service` or `usage/**`/`renewal/**` changes executing concurrently in `W27.1` and `W27.2`) are verified by those workers and at the Wave 27 post-merge gate.
3. **Host Isolation & GitNexus (`GITNEXUS_ABSENT`):** `127.0.0.1:8081` and all other host services/containers were left strictly untouched. `.gitnexus/` is absent in the isolated `w03` worktree; `W27.3` modified zero code symbols (`2` docs files only).
