# Sprint 2 — Loop 3 Acceptance & Release-Candidate Revalidation Report

- **Run ID:** `20261207-123040`
- **Sprint / Loop:** Sprint 2 — Loop 3 (12 Medium-Backlog Issues, Waves 35–37)
- **Loop 2 Base Commit (PR `#1369` head):** `3a634f40` (`origin/main` = `42e97690`)
- **Verified Wave 37 Post-`W37.1` Integration HEAD:** `003d04a5` (`003d04a5d12f61593a8ed901136c62dc7b636dda`)
- **Diff Footprint:** `68 files changed, +3,714 / -85` over `3a634f40` (`244 files changed, +18,060 / -675` cumulative over `42e97690`)
- **Decision Authority:** `DEC-032` (Sprint 2 Loop 3 12-issue plan; mandatory Stop-Before-Loop-4 Gate after `DEC-033`)
- **Architect Reviews:** **100% first-review `APPROVE`** across Waves 35 & 36 (`6 / 6` slices, `0` reworks), plus `W37.1` V28 alignment merged cleanly at `003d04a5`
- **Overall Gate Status at `003d04a5`:** **ACCEPTED / GREEN FOR STOP-BEFORE-LOOP-4 GATE** (subject to explicit Honest Known Gaps & Disclosures in §6)

---

## 1. Executive Summary & 12-Issue Acceptance Matrix (`003d04a5`)

Every `path:line` citation below is grounded directly in `003d04a5` and programmatically verified via `git show 003d04a5:<path>` (`TOTAL ERRORS: 0`).

| # | Linear Issue | Title / Scope | Wave / Task | Verified Code & Doc Grounding (`path:line` on `003d04a5`) | Disposition |
|---|---|---|---|---|---|
| 1 | **`DRG-1008`** | `[Deal desk #6]` Keep amendment rows out of the matrix open-route check | `W35.1` | `backend/services/approval-routing/src/main/java/com/opencrm/approval/service/ApprovalMatrixService.java:152-158` (`submitForApproval` filters out `ApprovalType.CONTRACT_MODIFICATION` before checking open matrix rows); `backend/services/approval-routing/src/main/java/com/opencrm/approval/service/ApprovalMatrixService.java:226-231` (inbox filter excludes `CONTRACT_MODIFICATION`); `backend/services/approval-routing/src/test/java/com/opencrm/approval/service/ApprovalMatrixSubmissionIntegrationTest.java:231-245` (Docker PG16 IT proving open amendment row does not block matrix submission) | **VERIFIED** (`approval-routing` `309` unit + `31/31` PG16 ITs PASS) |
| 2 | **`DRG-1009`** | `[Deal desk #8]` Stamp the quote's account on matrix and amendment rows (also covers `DRG-1001` amendment half) | `W35.1`, `W36.2` | **`approval-routing`:** `backend/services/approval-routing/src/main/java/com/opencrm/approval/dto/SubmitForApprovalRequest.java:42` (`quoteAccountId`); `backend/services/approval-routing/src/main/java/com/opencrm/approval/service/ApprovalMatrixService.java:177,188,222,230` (stamps `accountId` on matrix rows & enforces caller account scope); `backend/services/approval-routing/src/main/java/com/opencrm/approval/amendment/AmendmentQuoteFacts.java:18-31`; `backend/services/approval-routing/src/main/java/com/opencrm/approval/amendment/HttpAmendmentQuoteFactsSource.java:184` (reads `customerExternalId` fallback `accountId`); `backend/services/approval-routing/src/main/java/com/opencrm/approval/amendment/AmendmentApprovalService.java:185,275,450` (stamps `accountId` & scopes lookups with identical `404`); `backend/services/approval-routing/src/test/java/com/opencrm/approval/amendment/AmendmentApprovalIntegrationTest.java:245-260`; `backend/services/approval-routing/src/test/java/com/opencrm/approval/service/ApprovalMatrixSubmissionIntegrationTest.java:296-336`. **`quote-service`:** `backend/services/quote-service/src/main/java/com/opencrm/quote/client/RoutingMatrixSubmitRequest.java:26-28`; `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalMatrixBff.java:75` (server-derived `quote.getCustomerExternalId()`); `backend/services/quote-service/src/test/java/com/opencrm/quote/approval/ApprovalMatrixBffTest.java:296-315`; `backend/services/quote-service/src/test/java/com/opencrm/quote/approval/AmendmentCrossTenantServiceTokenSecurityTest.java:142,172` | **VERIFIED** (`approval-routing` `309` unit + `31/31` PG16 ITs; `quote-service` `1,042` unit + `84/84` PG16 ITs PASS) |
| 3 | **`DRG-1000`** | `DRG-560 F-4`: publish outbox & history audit events on amendment approve/reject via single shared publisher | `W35.1` | `backend/services/approval-routing/src/main/java/com/opencrm/approval/service/ApprovalDecisionEventPublisher.java:21-54` (sole shared publisher for `APPROVAL_GRANTED_V1`, `QUOTE_APPROVAL_REJECTED_V1`, `APPROVAL_REJECTED_V1` preserving `EventContractFitnessTest`); `backend/services/approval-routing/src/main/java/com/opencrm/approval/service/ApprovalService.java:56,69,227,252`; `backend/services/approval-routing/src/main/java/com/opencrm/approval/amendment/AmendmentApprovalService.java:93,299-301,328-331` (emits outbox events + `historyRecorder` timeline entries atomically on approve/reject); `backend/services/approval-routing/src/test/java/com/opencrm/approval/amendment/AmendmentApprovalIntegrationTest.java:155-160,223-232` (PG16 outbox + `approval_timeline_entries` proof) | **VERIFIED** (`EventContractFitnessTest` `6/6` + `approval-routing` `31/31` PG16 ITs PASS) |
| 4 | **`DRG-1035`** | Amendment endpoints: `quoteId` pattern check (`^[A-Za-z0-9_-]{1,64}$` + positive numeric on quote BFF, HTTP `400`) | `W35.1`, `W36.2` | **`approval-routing`:** `backend/services/approval-routing/src/main/java/com/opencrm/approval/amendment/AmendmentApprovalService.java:72-73,148-151,165,229,245,272` (`QUOTE_ID_PATTERN`, `400 INVALID_AMENDMENT_APPROVAL_REQUEST`); `backend/services/approval-routing/src/main/java/com/opencrm/approval/amendment/AmendmentApprovalController.java:45,53,60`. **`quote-service` BFF:** `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/AmendmentApprovalBff.java:31-33,43-71,74,84,91` (`parseValidQuoteId` & `requirePositiveQuoteId` reject null/zero/negative/malformed/traversal before DB or downstream call); `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/AmendmentApprovalBffController.java:26-27,35,45`; `backend/services/quote-service/src/test/java/com/opencrm/quote/approval/AmendmentApprovalBffTest.java:201-228`; `backend/services/quote-service/src/test/java/com/opencrm/quote/approval/AmendmentCrossTenantServiceTokenSecurityTest.java:219-245` | **VERIFIED** (`approval-routing` `309` unit; `quote-service` `1,042` unit + MockMvc `400` proofs PASS) |
| 5 | **`DRG-1038`** | `Test: ARR_DELTA_UNKNOWN revision-mismatch` | `W35.1` | `backend/services/approval-routing/src/main/java/com/opencrm/approval/amendment/Oq17Derivation.java:77-110`; `backend/services/approval-routing/src/test/java/com/opencrm/approval/amendment/Oq17QuoteFactsTest.java:134-154` (`revisionMismatchFailsClosedAsArrDeltaUnknown` proves quote `observedRevision` vs live schedule `commercialRevision` mismatch fails closed as `ARR_DELTA_UNKNOWN`) | **VERIFIED** (`approval-routing` `309` unit PASS) |
| 6 | **`DRG-1023`** | `[Pricing F10]` Observe-only contract for margin & guidance bands (`AC-MG-1..6` + `409` overlap fix) | `W35.2`, `W36.3` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/guidance/GuidanceBandService.java:38,48-61,165-173` (`HTTP 409 CONFLICT` `GUIDANCE_BAND_OVERLAP` fix); `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:24-25,103-125`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/procedure/WaterfallExecutorTest.java:171-231` (`AC-MG-1/2/4/5`); `backend/services/pricing-service/src/test/java/com/opencrm/pricing/guidance/GuidanceBandApiIntegrationTest.java:97,131` (Docker PG16 `409` proof); `docs/backlog/REQ-pricing-margin-guidance.md:1-89` (`AC-MG-1..6`, `0` blockers on observe-only contract) | **VERIFIED** (`pricing-service` `1,071` unit + `105/105` PG16 ITs PASS; `0` doc errors) |
| 7 | **`DRG-1026`** | `[Pricing F5]` Maintenance & conversion specs lifted into testable ACs (`AC-MN-1..5`, `AC-CV-1..5`) | `W35.2`, `W36.3` | `backend/services/pricing-service/src/test/java/com/opencrm/pricing/maintenance/MaintenancePricingServiceTest.java:390-473` (`AC-MN-1..5` worked figures & error codes); `backend/services/pricing-service/src/test/java/com/opencrm/pricing/conversion/ConversionPricingServiceTest.java:355,397-458` (`AC-CV-1..5` worked figures, gross cap & 100-replay determinism); `docs/backlog/REQ-pricing-maintenance-conversion.md:1-115` (Owner Decisions 6 & 7 explicitly `NEEDS_OWNER (drg only)`) | **VERIFIED** (`pricing-service` `1,071` unit + `105/105` PG16 ITs PASS; Decisions 6 & 7 held open) |
| 8 | **`DRG-1030`** | `[Pricing F1]` Waterfall order, discount stacking, tie-break & ceiling (`AC-WF-1..7`) | `W35.2`, `W36.3` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:24-100`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/procedure/WaterfallExecutorTest.java:233-293` (`AC-WF-1/3/5/6`); `docs/backlog/REQ-pricing-waterfall-stacking.md:1-93` (`R2` Decision 2 & `R3` Decision 3 explicitly `NEEDS_OWNER (drg only)`) | **VERIFIED** (`pricing-service` `1,071` unit PASS; Decisions 2 & 3 held open) |
| 9 | **`DRG-1027`** | `[Pricing F2]` Contracted price `FINAL` vs `BASE` policy & validity bounds (`AC-CP-1..6`) | `W35.2`, `W36.3` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/contracted/ContractedPriceService.java:30-51,105-140`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/contracted/ContractedPriceServiceTest.java:193-261` (`AC-CP-3..6`); `docs/backlog/REQ-pricing-contracted-policy.md:1-80` (`CP-1` Decision 1 explicitly `NEEDS_OWNER (drg only)`) | **VERIFIED** (`pricing-service` `1,071` unit PASS; Decision 1 held open) |
| 10 | **`DRG-1028`** | `[Pricing F3]` Per-currency pricing, ISO 4217 rounding & stale-FX (`AC-FX-1..6`) | `W35.2`, `W36.3` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRateService.java:23-84`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/currency/CurrencyRounding.java:10-64`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/currency/CurrencyRateServiceTest.java:46-57,83-135`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/currency/CurrencyRoundingTest.java:15-28,75-83` (`AC-FX-1..3`); `docs/backlog/REQ-pricing-multicurrency-fx.md:1-86` (`FX-1` / stale-rate days / single FX source Decision 4 explicitly `NEEDS_OWNER (drg only)`) | **VERIFIED** (`pricing-service` `1,071` unit PASS; Decision 4 held open) |
| 11 | **`DRG-1029`** | `[Pricing F8]` Pre-build dealer price-list requirement (`AC-DL-1..5`, zero dealer code) | `W36.3` | `docs/backlog/REQ-pricing-dealer-price-lists.md:1-77` (explicitly proves **zero dealer price-list code on `main`**, grounded in `docs/plans/drg-497-dealer-price-lists-decision-brief.md:15-61`; `DL-1` Decision 10 / `DRG-497` `D1`–`D6` preserved explicitly `NEEDS_OWNER (drg only)`) | **VERIFIED** (pre-build spec only; `0` dealer code; Decision 10 held open) |
| 12 | **`DRG-498`** | `[BC-16-03]` Deal registration (`V28`, conflict detection, RBAC, `PUBLISHED` contracts) | `W35.3`, `W36.1`, `W37.1` | **`libs/common` (`DEC-032` authorized):** `backend/libs/common/src/main/java/com/opencrm/common/event/EventContractRegistry.java:581-592,665-666` (`DEAL_REGISTERED_V1` & `REGISTRATION_APPROVED_V1` `PUBLISHED`); `backend/libs/common/src/main/java/com/opencrm/common/event/KafkaTopics.java:194-195`; `backend/libs/common/src/main/java/com/opencrm/common/event/dto/DealRegisteredEvent.java:20-31`; `backend/libs/common/src/main/java/com/opencrm/common/event/dto/RegistrationApprovedEvent.java:19-27`. **`crm-service` `V28` & domain:** `backend/services/crm-service/src/main/resources/db/migration/V28__deal_registrations.sql:4-44`; non-`CASCADE` rollback `backend/services/crm-service/src/main/resources/db/rollback/V28__drop_deal_registrations.sql:8-11`; `backend/services/crm-service/src/main/ops/field-registry-v21-preflight.sql:66-68`; `backend/services/crm-service/src/main/java/com/opencrm/crm/deal/registration/DealRegistrationService.java:43,58-180` (duplicate-account `CONFLICT_FLAGGED` + atomic outbox publish); `backend/services/crm-service/src/main/java/com/opencrm/crm/deal/registration/DealRegistrationController.java:29-75`; `backend/services/crm-service/src/main/java/com/opencrm/crm/deal/registration/DealRegistrationSecurityConfiguration.java:31-51` (`OpenCrmSecurityCustomizer`). **ITs & `W37.1` V27-tip alignment:** `backend/services/crm-service/src/test/java/com/opencrm/crm/deal/registration/DealRegistrationIntegrationTest.java:64-205` (`.target("28")` rollback/remigrate); `backend/services/crm-service/src/test/java/com/opencrm/crm/event/RenewalOpportunityMigrationIntegrationTest.java:44` (`.target("27")`); `backend/services/crm-service/src/test/java/com/opencrm/crm/fields/FieldRegistryMigrationIntegrationTest.java:98,141`; `backend/services/crm-service/src/test/java/com/opencrm/crm/fields/FieldRegistryPreflightIntegrationTest.java:186` | **VERIFIED** (`libs/common` `429` unit incl. `EventContractFitnessTest` `6/6`; `crm-service` `735` unit + `187/187` PG16 ITs PASS; `SecurityBaselineFitnessTest` `18/18`) |

---

## 2. Complete Loop 3 Commit Ledger (`3a634f40..003d04a5`)

All 7 non-merge worker commits across Waves 35–37 integrated cleanly (`68 files changed, +3,714 / -85` Loop 3 delta; `244 files changed, +18,060 / -675` cumulative over `42e97690`), with **100% first-review Architect `APPROVE` across Waves 35 & 36 (`6 / 6` slices, `0` reworks)**:

| Wave / Task | Worker | Commit SHA | Issue(s) | Commit Subject |
|---|---|---|---|---|
| `W35.1` | `w01` | `7810f38d` | `DRG-1008`, `DRG-1009`, `DRG-1000`, `DRG-1035`, `DRG-1038` | `feat(approval-routing): DRG-1008/1009/1000/1035/1038 deal-desk, account scoping, single-emitter amendment events, and quoteId guard` |
| `W35.2` | `w02` | `fda4ce1a` | `DRG-1023`, `DRG-1026`, `DRG-1030`, `DRG-1027`, `DRG-1028` | `test(pricing-service): DRG-1023/1026/1027/1028/1030 AC verification & 409 guidance overlap fix` |
| `W35.3` | `w03` | `7b7d49c2` | `DRG-498` (`DEC-032` authorized) | `feat(common): register DRG-498 DealRegistered & RegistrationApproved RESERVED event contracts (DEC-032)` |
| `W36.1` | `w01` | `e33da087` | `DRG-498` | `feat(crm-service): DRG-498 partner deal registration V28, conflict detection, RBAC, and PUBLISHED contracts` |
| `W36.2` | `w02` | `263113c1` | `DRG-1009`, `DRG-1035` | `feat(quote-service): DRG-1009 quoteAccountId propagation & DRG-1035 quoteId pattern guard` |
| `W36.3` | `w03` | `a87283aa` | `DRG-1023`, `DRG-1026`, `DRG-1030`, `DRG-1027`, `DRG-1028`, `DRG-1029` | `docs(pricing): add 6 code-grounded Pricing-F* requirement specs (DRG-1023/1026/1027/1028/1029/1030)` (`153` citations / `47` links, `0` errors) |
| `W37.1` | `w01` | `e3559878` | `DRG-498` (V27-tip IT & preflight sync) | `test(crm-service): align V27-tip migration ITs and ops preflight allowlist with V28 deal_registrations` |

---

## 3. Verified Wave 37 Integrated Release-Candidate Gate Metrics (`003d04a5`)

### 3.1 Flyway Ordering & Non-`CASCADE` Rollback Audit (`scripts/ci/check-flyway-order.sh`)
- **Result:** **`Flyway order check OK against origin/main`**.
- **Single Strictly Additive Migration Landed in Loop 3:**
  - `backend/services/crm-service/src/main/resources/db/migration/V28__deal_registrations.sql:4-44` paired with non-`CASCADE` manual rollback `backend/services/crm-service/src/main/resources/db/rollback/V28__drop_deal_registrations.sql:8-11`, `.target("28")` Docker PG16 rollback/remigrate proof (`backend/services/crm-service/src/test/java/com/opencrm/crm/deal/registration/DealRegistrationIntegrationTest.java:156-205`), and V21 preflight allowlist entry (`backend/services/crm-service/src/main/ops/field-registry-v21-preflight.sql:66-68`).
- **Repository Rollback Hygiene at `003d04a5`:** **`54 / 54`** total repo rollback scripts under `backend/**/src/main/resources/db/rollback/*.sql` are non-`CASCADE` (`0` executable `CASCADE` statements).

### 3.2 Full `19/19` Maven Reactor Unit Suite (`scripts/ci/backend-unit.sh` on `7a0aad8d`; `W37.1` touched only 3 IT files + 1 ops preflight SQL)
- **Aggregate Result:** **`BUILD SUCCESS` — `6,704` tests run, `0` failures, `0` errors, `2` pre-existing skipped (`pricebook-service`), `0` Testcontainers started.**
- **Per-Module Breakdown (`19/19` reactor modules GREEN):**
  - `libs/common`: `429` (incl. `EventContractFitnessTest` `6/6` PASS)
  - `libs/security`: `139` (incl. `SecurityBaselineFitnessTest` `18/18` PASS)
  - `libs/rules-engine`: `55`
  - `libs/jev-decision`: `66`
  - `libs/audit`: `16`
  - `crm-service`: `735`
  - `gateway-service`: `191`
  - `pricing-service`: `1,071`
  - `pricebook-service`: `196` (`2` pre-existing skipped)
  - `product-service`: `468`
  - `quote-service`: `1,042`
  - `ai-service`: `500`
  - `configuration-engine`: `288`
  - `approval-routing`: `309`
  - `document-generation`: `139`
  - `contract-asset-management`: `971`
  - `authorization-service`: `34`
  - `order-service`: `55`

### 3.3 Combined Docker PostgreSQL 16 Integration Suite Across All 4 Modified Loop 3 Services (`003d04a5`)
- **Aggregate Result:** **`407 / 407 PASS` (`0` failures, `0` errors, `0` skipped):**

| Modified Loop 3 Service | Docker PG16 ITs Passed | Highlights |
|---|---:|---|
| `crm-service` | **187 / 187** | Incl. `DealRegistrationIntegrationTest` `2/2`, `FieldRegistryMigrationIntegrationTest` `3/3`, `FieldRegistryPreflightIntegrationTest` `7/7`, `RenewalOpportunityMigrationIntegrationTest` `1/1` |
| `pricing-service` | **105 / 105** | Incl. `GuidanceBandApiIntegrationTest` `1/1` (`HTTP 409` `GUIDANCE_BAND_OVERLAP` proof) |
| `quote-service` | **84 / 84** | Full `quote-service` PG16 integration suite |
| `approval-routing` | **31 / 31** | Incl. `AmendmentApprovalIntegrationTest` (`DRG-1000` outbox + timeline, `DRG-1009` account scoping) & `ApprovalMatrixSubmissionIntegrationTest` (`DRG-1008`, `DRG-1009`) |
| **Total (4 Modified Services)** | **407 / 407** | **`0` failures, `0` errors, `0` skipped** |

### 3.4 Full `21/21` Nx Frontend Workspace (`scripts/ci/frontend.sh` on `7a0aad8d`; `0` frontend edits in Loop 3)
- **Aggregate Result:** **`100%` GREEN across all 21 Nx projects** (build, lint, typecheck, and Vitest test suites).

---

## 4. Standing Holds & Forbidden-Path Audit (`3a634f40..003d04a5`)

- **Forbidden Paths Touched (`3a634f40..003d04a5`):** **`0` unauthorized violations** — strictly additive `DEC-032`-authorized `DRG-498` event contracts in `libs/common` only; `DocumentApplyOrchestrator.java`, `gateway-service/**`, all `application*.yml` files, `.github/**`, `Jenkinsfile`, `docs/ci-contract.yaml`, `scripts/ci/**`, `frontend/proxy.conf.json`, and `frontend/package*.json` are **100% untouched**.
- **Code Guardrails:** `0` literal `KafkaTemplate`, `convertAndSend`, or `"system"` actor fallback strings in production Java; `0` static `EventContractRegistry` imports; `0` frontend edits or `@ngrx` additions.
- **Standing Runtime Holds Verified Untouched at `003d04a5`:**

| Standing Hold / Invariant | Committed State (`003d04a5`) | Verified Citation (`path:line` on `003d04a5`) | Status |
|---|---|---|---|
| `approvals.legacy-local-read-enabled` (ADR-005 dual-read hold) | **`true`** | `backend/services/quote-service/src/main/resources/application.yml:95` | **HELD / SAFE** |
| `opencrm.saga.enabled` (Q2R saga listener, sweeper & `/api/v1/sagas`) | **`false`** | `backend/services/order-service/src/main/resources/application.yml:37-38` | **HELD / OFF** |
| `opencrm.outbox.relay.enabled` (ADR-018 outbox relay) | **`false`** | `backend/libs/common/src/main/java/com/opencrm/common/event/OutboxProperties.java:14,25` | **HELD / OFF** |
| `DRG-560` / `DRG-1036` submitter & decider allowlists | **Empty defaults** | `backend/services/approval-routing/src/main/resources/application.yml:67-68`; `backend/services/approval-routing/src/main/java/com/opencrm/approval/config/ApprovalDeciderProperties.java:25` | **HELD / EMPTY** |
| CRM Kafka consumer & Jev flags (`DRG-498` adds zero enabled flags) | **`false`** | `backend/services/crm-service/src/main/resources/application.yml:110,141,146` | **HELD / OFF** |
| `opencrm.amendment.s4.enabled` & `document-path-tenants` (`DRG-584`) | **`false`** / **`""`** | `backend/services/contract-asset-management/src/main/resources/application.yml:86-90` | **HELD / SAFE** |
| `opencrm.pricing.ramp.enabled` & `acv-version` | **`false`** / **`legacy`** | `backend/services/pricing-service/src/main/resources/application.yml:108-117`; `backend/services/quote-service/src/main/resources/application.yml:121-122` | **HELD / SAFE** |
| `opencrm.jev.*.enabled` (ADR-015 Jev advisory across services) | **`false`** (`transport: noop`) | `backend/libs/jev-decision/src/main/java/com/opencrm/jev/JevProperties.java:13,17,54`; `backend/services/quote-service/src/main/resources/application.yml:107-117` | **HELD / OFF** |

---

## 5. Cumulative Sprint 2 Progress Summary (`42e97690..003d04a5`)

- **Loop 1 (Waves 27–30):** 12 P0/Critical/High issues verified & accepted (PR `#1368`).
- **Loop 2 (Waves 31–34):** 12 High-Priority issues verified & accepted (PR `#1369`, `3a634f40`).
- **Loop 3 (Waves 35–37):** 12 Medium-Backlog issues verified & accepted at `003d04a5` (`36` Sprint 2 issues complete across Loops 1–3).
- **Cumulative Diff Over `origin/main` (`42e97690..003d04a5`):** `244 files changed, +18,060 / -675` (`54 / 54` non-`CASCADE` rollback scripts).

---

## 6. Honest Known Gaps & Disclosures

1. **Notion MCP `401 unauthorized`:** `notionApi` MCP returned `401 unauthorized` (`Authorization header must use the format "Bearer <token>"`); zero Notion pages were synced or fabricated. The six versioned `docs/backlog/REQ-pricing-*.md` specifications in git are the authoritative record until the owner restores Notion credentials.
2. **Post-Merge GitNexus Analysis:** `.gitnexus/` is absent in this isolated worker worktree (`GITNEXUS_ABSENT`). Post-merge GitNexus `analyze --force --index-only` + `detect-changes` runs immediately after `W37.2` merges on the integration checkout; any `HIGH`/`CRITICAL` risk will be surfaced unwaived in `DEC-033`.
3. **Docker PostgreSQL 16 IT Scope:** Docker PG16 ITs executed across all 4 modified Loop 3 services (`407/407` PASS: `crm-service` `187`, `pricing-service` `105`, `quote-service` `84`, `approval-routing` `31`). Untouched sibling services were verified via the full `19/19` Maven reactor unit suite (`6,704/0`, `2` pre-existing skipped in `pricebook-service`), not re-run on Docker PG16 in Loop 3 (previously verified `631/631` PASS in Loop 2 on `669abda6`).
4. **Live Browser UAT Scripts Not Executed:** Live browser UAT scripts (`uat-cdk-ux.mjs`, `uat-crm-smoke.mjs`, `uat-full.mjs`, `chaos-crm.mjs`, `uat-jev-local.mjs`) were not executed (`0` frontend files were edited in Loop 3; `scripts/ci/frontend.sh` verified all `21/21` Nx projects GREEN).
5. **Open Owner Decisions & `CODEOWNERS` Governance:** All 7 Pricing-F* `NEEDS_OWNER (drg only)` decisions (`Decisions 1, 2, 3, 4, 6, 7, 10` across `REQ-pricing-contracted-policy.md`, `REQ-pricing-waterfall-stacking.md`, `REQ-pricing-multicurrency-fx.md`, `REQ-pricing-maintenance-conversion.md`, and `REQ-pricing-dealer-price-lists.md`) remain explicitly open for owner `drg` (zero invented policies, thresholds, roles, or dealer code). `@drgamtd0` `CODEOWNERS` review applies to `backend/services/crm-service/src/main/resources/db/migration/V28__deal_registrations.sql`.
6. **Mandatory Stop-Before-Loop-4 Gate (`DEC-032` / `DEC-033`):** No Loop 3 PR has been pushed, no Loop 3 Linear issue state updates have been made, and Sprint 2 Loop 4 has **not** started pending explicit owner approval.
