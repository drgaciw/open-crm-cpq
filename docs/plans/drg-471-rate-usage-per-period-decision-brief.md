# DRG-471 — [BC-09-03] Rate usage per period — Decision brief

**Status:** Accepted — Owner sign-off by `drg` at `2026-12-07 23:00 UTC` (`18:00 EST`) per `DEC-013`.  
**Story:** DRG-471 (`[BC-09-03]` Rate usage per period — `RateUsage` · `RatedUsage` · `UsageRated` · `GetUsageSummary`; Backlog, High, 8 pts, Phase 3 Revenue Tail). Related: DRG-557, DRG-337, DRG-470, DRG-569, DRG-570, DRG-435, DRG-584 (S6), DRG-667.  
**Owner decision:** Accepted (recommended `OQ-471-1..7` defaults adopted per `DEC-013`) — `drg` at `2026-12-07 23:00 UTC` (`18:00 EST`).  
**Base:** `factory/20261207-123040/w02` at `f1ab983a91f31b4a1696b567cbe99879e5d34fda`.

> **Owner Sign-Off (`2026-12-07 23:00 UTC` / `18:00 EST`, Project Owner `drg`):**
>
> > "i am the owner, i sign off on:
> > • DRG-337 / DRG-470 / DRG-471 / DRG-557 / DRG-569 (usage ingestion/rating/true-up — Proposed briefs awaiting owner words)
> > • DRG-687 (ADR-041 opportunity-service extraction — Proposed ADR awaiting acceptance)
> > • DRG-582 / DRG-625 (S4 rollout & DEF-582-1 — held behind OQ-582-* and AssetLifecycleReadiness)
> > proceed with the parallel implementation of these"
>
> **Adopted `OQ-471-*` Defaults (`DEC-013`, Waves 08–10):** Recommended `OQ-471-1..7` defaults are adopted for Waves 08–10 parallel implementation: `USAGE_RATED_V1` (`cpq.contract.usage.rated`) staged `RESERVED` in `backend/libs/common` in Wave 08 (promoted `PUBLISHED` atomically with CAM's single outbox emitter in Wave 10, strictly separate from S6 / `DRG-584`, `OQ-471-6`); pure deterministic per-period rating calculator in Wave 09 consuming pinned `(rateScheduleUuid, rateScheduleVersion)` `DRG-337` snapshots without cross-service DB reads (`OQ-471-3`); Wave 10 CAM strictly additive `V1_31__create_rated_usage_and_trueup_tables.sql` (+ manual rollback, `OQ-471-2`), immutable frozen-period ratings with superseding/delta adjustment runs for late arrivals (`OQ-471-4`), atomic BC-20 `AuditTrailService` (`com.opencrm:audit`) + SHA-256 trace (`OQ-471-5`), and fail-closed DTO-only `RateUsage` / `GetUsageSummary` REST API scoped strictly by verified JWT `tid` (`ADR-006`/`ADR-016`, `OQ-471-7`).
>
> **Unsigned-off standing holds remain untouched:** `approvals.legacy-local-read-enabled=true` (`ADR-005`), all `opencrm.jev.*.enabled=false` (`ADR-014`/`ADR-015`), `opencrm.pricing.ramp.enabled=false` & `opencrm.pricing.metrics.acv-version=legacy` (`ADR-023` D-03/D-06/D-09), `opencrm.saga.enabled=false` (G03), `opencrm.outbox.relay.enabled=false` (`ADR-025` D-07), `opencrm.crm.*.kafka.enabled=false`, `frontend/proxy.conf.json` (`:8080`), and zero NgRx.

> *Historical pre-sign-off notice (`DEC-007`, preserved for provenance):* This document was originally authored as a docs-only **Proposed** Decision Brief prior to the `2026-12-07 23:00 UTC` owner sign-off recorded above.

---

## 1. Summary & Per-AC Status (verified at `f1ab983a`)

DRG-471 (`[BC-09-03]`) asks for period usage rating (`RateUsage(period)`), turning ingested period usage into a durable `RatedUsage` result using quoting-time `RateTier` definitions, emitting a downstream billing event, and exposing a summary read model for account managers. It has four acceptance criteria:

1. **AC1:** `RateUsage(period)` rates period usage through DRG-337 (BC-03-12) `RateTier` definitions into `RatedUsage`.
2. **AC2:** Rating is deterministic and records a BC-20 calculation/audit trace.
3. **AC3:** A `UsageRated` event is emitted via transactional outbox feeding BC-10 (Billing).
4. **AC4:** `GetUsageSummary` exposes period/account usage summaries for account managers.

**None of the four ACs is met at `f1ab983a91f31b4a1696b567cbe99879e5d34fda`, and none can be built yet without bypassing recorded governance and prerequisite gates.** Every upstream dependency (`DRG-557`, `DRG-337`, `DRG-470`, plus sibling policy/provenance briefs `DRG-569` and `DRG-570`) remains `Proposed` or `HELD`, and no BC-10 billing service exists.

**Proposed default:** Keep **DRG-471** in `Backlog` until upstream prerequisites (`DRG-557` `OQ-557-1..6`, `DRG-337` dedicated `REQ-usage-tier-rating` + `OQ-337-1..14`, and `DRG-470` `OQ-470-1..4` + ingestion store) close and owner `drg` closes `OQ-471-1..OQ-471-7` below (`OQ-471-7` carries the explicit implementation release gate).

### Per-AC Ground-Truth Matrix (`f1ab983a91f31b4a1696b567cbe99879e5d34fda`)

| AC | Status at `f1ab983a` | Verified Codebase Evidence | Blocking Upstream Gate(s) |
| --- | --- | --- | --- |
| **AC1** `RateUsage(period)` → `RatedUsage` via DRG-337 BC-03 `RateTier` | **Not met (Upstream-blocked).** No usage rating service, `RatedUsage` aggregate/table, `UsageRecord` store, or `RateTier` model exists. | Full `rg` over `backend/` for `IngestUsage`, `UsageRecord`, `usage_record`, `RateUsage`, `RatedUsage`, `UsageRated`, `GetUsageSummary`, `RateTier`, `rate_tier`, `DRG-470`, and `DRG-471` returns **0 matches**. `QuoteAcceptedEvent.LineItemSnapshot` (`backend/libs/common/src/main/java/com/opencrm/common/event/dto/QuoteAcceptedEvent.java:215-242`) carries no `RateTier` schedule. CAM intentionally excludes `SAAS_USAGE_METERED` / `SAAS_USAGE` / `SAAS_CREDITS` in `SubscriptionModelClassifier` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/service/SubscriptionModelClassifier.java:20-38`) and `AcceptedRampValidator` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/service/AcceptedRampValidator.java:24-29`). | `DRG-557` (`OQ-557-1..6`), `DRG-337` (`REQ-usage-tier-rating` + `OQ-337-1..14`, `DEC-003`/`DEC-005`), `DRG-470` (`OQ-470-1..4`) |
| **AC2** Deterministic rating & BC-20 trace | **Not met (Upstream-blocked).** No usage rating engine or usage-rating BC-20 audit entry exists. | Zero rating calculation or trace code for usage exists in `backend/`. `backend/libs/audit` (`AuditTrailService.java:33-107`) is wired in `crm-service` (`backend/services/crm-service/pom.xml:30`) and `pricing-service` (`backend/services/pricing-service/pom.xml:32`), but **not** in `contract-asset-management/pom.xml` (no `audit_entries` migration in CAM). | `DRG-337` (`RateTier` math/rounding spec), `DRG-470` AC3 / `DRG-570` (period window & freeze semantics), `OQ-471-5` |
| **AC3** `UsageRated` event feeding BC-10 (Billing) | **Not met (Upstream-blocked).** No `UsageRated` contract or topic exists, and no BC-10 billing service exists. | `rg -ni 'usage\|meter\|rated'` over `backend/libs/common/src/main/java/com/opencrm/common/event/KafkaTopics.java` (64 topic constants) and `EventContractRegistry.java` (64 contracts: 58 `PUBLISHED`, 6 `RESERVED`) returns **0 matches**. `backend/services/` contains 13 services (`ai-service`, `approval-routing`, `authorization-service`, `configuration-engine`, `contract-asset-management`, `crm-service`, `document-generation`, `gateway-service`, `order-service`, `pricebook-service`, `pricing-service`, `product-service`, `quote-service`) — **no BC-10 billing service**. | `OQ-471-6`, `DRG-470` (`OQ-470-3`), BC-10 billing consumer absence, S6 (`DRG-584`) hold |
| **AC4** `GetUsageSummary` for account managers | **Not met (Upstream-blocked).** No endpoint, DTO, query, or gateway route exists. | `rg` for `GetUsageSummary` across `backend/` returns **0 matches**. No usage read route exists in CAM, `pricing-service`, `crm-service`, or `gateway-service`. Existing CAM tenant helpers (`CallerTenant.java:12-13`) enforce role + JWT `tid` only (no account-manager / `account_id` claim scoping). | `AC1` store placement (`OQ-471-2`), `OQ-471-7` (DTO contract, ADR-016 RBAC, release gate) |

---

## 2. Upstream Dependency DAG & Gates

### Dependency Flow

```text
DRG-557 (Meter model + CommitmentLine metric; OQ-557-1..6, In Review)
   │
   ├──► DRG-470 (BC-09-02 Idempotent IngestUsage + UsageIngested; OQ-470-1..4, Backlog)
   │       │
   ├──► DRG-569 (Capacity true-up policy knobs; OQ1..11, In Review)   [sibling boundary]
   │       │
   ├──► DRG-570 (Provenance, dispute & frozen snapshot; OQ1..8, In Review) [freeze/dispute]
   │       │
DRG-337 (BC-03-12 Quoting RateTier + REQ-usage-tier-rating; OQ-337-1..14, HELD / DEC-003)
   │       │
   ▼       ▼
DRG-471 (BC-09-03 RateUsage(period) → RatedUsage + BC-20 trace + UsageRated + GetUsageSummary)
   │                                                                   [THIS BRIEF: Proposed]
   ▼
BC-10 Billing (no service in backend/services/ at f1ab983a)
```

### Recorded Gates Blocking DRG-471

| Upstream / Gate | Source Anchor (verified at `f1ab983a`) | Current State | Blocking Effect on DRG-471 |
| --- | --- | --- | --- |
| **DRG-557** — Capacity & meter model (`OQ-557-1..6`, `OQ-557-IMPL`) | `docs/renewals-amendments/prereq/story-drg-557-capacity-meter-decision-brief.md:7,86-96,160-168,201` | Linear `In Review`; all forks `Status: Proposed`, blank owner slots. Explicit **NO-GO** on `MeterReading` persistence and commitment-line metric enforcement. | Only free-string `amendment_document_lines.metric varchar(64)` exists (`backend/services/contract-asset-management/src/main/resources/db/migration/V1_7__contract_documents.sql:231`), which `OQ-557-1` explicitly rejects as the commercial metric model. Without a commitment-line metric and reading body, `DRG-470` and `DRG-471` have no canonical unit/entity schema. |
| **DRG-337** — Usage-tier rating for quoting (`REQ-usage-tier-rating`, `OQ-337-1..14`, `DEC-003`/`DEC-005`) | `docs/renewals-amendments/prereq/story-drg-337-usage-tier-decision-brief.md:3,50,91-108,256-262`; `docs/plans/drg-337-usage-tier-acceptance-verification.md:18-24,39-44` | Linear `Backlog`; **HELD / GOVERNANCE NO-GO** (locked by `DEC-003` & `DEC-005`). No `REQ-usage-tier-rating` in `docs/backlog/`; `OQ-337-1..14` all `Proposed` with blank owner slots; ADR-023 D-09 split intact. | `DRG-471` AC1 explicitly depends on DRG-337's `RateTier` model and quoting-time handoff artifact (`OQ-337-2` boundary vs BC-03-05 `DRG-435`; `OQ-337-3` handoff to BC-09-03). Zero `RateTier` types or handoff fields exist on `QuoteAcceptedEvent` or in `pricing-service`/`contract-asset-management`. |
| **DRG-470** — Idempotent usage ingestion (`OQ-470-1..4`) | `docs/plans/drg-470-idempotent-usage-ingestion-decision-brief.md:3-6,22,34-38,79-85` | Linear `Backlog`; `Status: Proposed`, blank owner slot, open `OQ-470-1..4`. Zero ingestion table, endpoint, or `UsageIngested` event exists. | `RateUsage(period)` has no persisted period readings to aggregate or rate until `DRG-470` closes `OQ-470-1..4` and lands the idempotent reading store. |
| **DRG-569** — Capacity true-up policy (`OQ1..OQ11`) | `docs/renewals-amendments/prereq/story-drg-569-capacity-true-up-decision-brief.md:3,18,46,82-97` | Linear `In Review`; `Status: Proposed`, `OQ1..OQ11` all blank owner slots; explicit product **NO-GO**. | Owns capacity true-up policy knobs (aggregation, window, tolerance, pack rounding, overage, arrears, true-down, rounding, dry-run, rung order, policy storage) and explicitly separates period usage rating (`:46`: *"Period usage rating. Not this policy."*). DRG-471 must not conflate metered usage tier rating with capacity true-up policy or implicitly decide `DRG-569` `OQ1..OQ11`. |
| **DRG-570** — Meter provenance, dispute & frozen snapshot (`OQ1..OQ8`) | `docs/renewals-amendments/prereq/story-drg-570-meter-provenance-decision-brief.md:3,20,36,88-120` | Linear `In Review`; `Status: Proposed`, `OQ1..OQ8` all blank owner slots (citing Adopted Cluster C `G1..G7` without reopening). | Owns reading status (`Provisional`/`Attested`/`Disputed`/`Corrected`), freeze timing (`snapshotId` + SHA-256 content hash), and post-freeze correction/dispute rules (citing RA-26/OQ6). `DRG-471` period freezing and late-arrival re-rating must stay aligned without adopting `DRG-570`'s open forks. |
| **Cluster C / S6 (`DRG-584`) & BC-10 Billing** | `docs/renewals-amendments/prereq/cluster-c-trueup-and-meters-decision-frame.md:40,369,400,419,503` | Adopted Cluster C defaults authorize *"no ingestion endpoint, no table"* (`:400`) and do *"not authorize S6 to emit a usage event"* (`:419`). S6 / `DRG-584` is not authorized (`:40`). No BC-10 service exists in `backend/services/`. | `UsageRated` (`AC3`) requires a new ADR-018 event contract explicitly separated from unauthorized S6 (`DRG-584`), and downstream BC-10 billing consumption cannot be end-to-end verified until a BC-10 service exists. |

### Explicitly Non-Acceptance Adjacent Artifacts (verified at `f1ab983a`)

Per `DEC-003`, `DEC-007`, and `docs/plans/drg-337-usage-tier-acceptance-verification.md:48-75`, the following landed artifacts share naming or domain proximity with usage or tiers and are **explicitly NOT** acceptance evidence for `DRG-337` or `DRG-471`:

| Adjacent Artifact | Verified `file:line` at `f1ab983a` | What It Actually Does | Why It Is NOT DRG-471 / BC-09-03 Acceptance |
| --- | --- | --- | --- |
| **`usage-overage-charge.drl` & DB-seeded `rule-002`** | `backend/services/pricing-service/src/main/resources/rules/usage-overage-charge.drl:1-19`; `backend/services/pricing-service/src/main/resources/db/migration/V2__seed_default_rules.sql:41-64`; `V8__guard_managed_seed_optional_inputs.sql:7-15` | Computes a single linear scalar overage `(actualUnits - includedUnits) * overageRate` on `QuoteFact` (`overageAmount`, `USAGE_OVERAGE_APPLIED`). | No multi-bracket `RateTier` schedule, no period aggregation, no `RatedUsage` persistence, no BC-20 trace, no `UsageRated` event. Moreover, `PricingExecutionService.java:489-491` inserts `Customer`, `PricingContext`, and `PricingLineResult` — **not** `QuoteFact` — so `rule-002` does not fire on live `/api/v1/pricing/execute`. |
| **`ProductType.SAAS_USAGE_METERED`** (and `SAAS_USAGE`, `SAAS_TIERED`, `SAAS_BASE_OVERAGE`, `SAAS_CREDITS`) | `backend/services/product-service/src/main/java/com/opencrm/product/catalog/ProductType.java:6`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/product/ProductType.java:11-16,35` | Catalog product-type enum classification and margin-floor scope mapping. | Classification enum only; explicitly excluded from scheduled ramp pricing (`PricingExecutionService.java:419`) and CAM subscription/ramp ingest (`SubscriptionModelClassifier.java:20-38`, `AcceptedRampValidator.java:26-29`). |
| **ADR-023 D-07 Period-Quantity Ramp Tiers (`RampPeriodPricer`)** | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/ramp/RampPeriodPricer.java:21-36,108-135` | Applies fixed `SAAS_SEAT_NAMED` discount tiers (7% at ≥100, 12% at ≥500, 18% at ≥1000) to each ramp period's own seat quantity (`UNIT_SCALE=4`, `MONEY_SCALE=2`, `HALF_UP`). | Explicitly fixed-recurring seat ramp pricing per Accepted ADR-023 D-07 / D-09 — **not** consumption-based usage-tier rating. |
| **DRG-432 `ProcedureStageType.TIER_VOLUME` & `PricingStages.tierVolume`** | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/ProcedureStageType.java:4-10`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:24-38,57-70` | Pure waterfall stage applying the single highest reached whole-line threshold `discountRate` (`fromQuantity <= quantity`) to the running unit price at scale 6 (`HALF_UP`). | Whole-line quantity threshold discount (adjacent to BC-03-05 `DRG-435`), **not** graduated/stairstep/block period usage rating or `RatedUsage` production. |

---

## 3. Reusable Landed Primitives (verified at `f1ab983a`)

When the upstream gates close and owner `drg` authorizes a future `DRG-471` slice, the repository already provides four sets of production-tested primitives that the implementation should reuse rather than reinvent:

1. **BC-20 Hash-Chained Audit Trail (`backend/libs/audit`):**
   - `AuditTrailService` (`backend/libs/audit/src/main/java/com/opencrm/audit/AuditTrailService.java:33-107`) provides `append(AppendAuditEntryCommand)` at `Isolation.SERIALIZABLE` (`:45-69`), `search(SearchAuditTrailQuery, Pageable)` (`:72-78`), and `verifyChainIntegrity()` (`:85-106`), backed by SHA-256 hex chaining in `AuditHashing` (`backend/libs/audit/src/main/java/com/opencrm/audit/AuditHashing.java:13-57`, 64-zero `GENESIS_HASH`).
   - **Reference adoption pattern:** `libs/audit` owns no schema (ADR-008). Adopting services declare `com.opencrm:audit` and add an `audit_entries` Flyway table with DB append-only triggers (`reject_audit_entries_mutation()`), as landed in `crm-service` (`backend/services/crm-service/pom.xml:30`, `V20__audit_entries.sql:18-57`) and `pricing-service` (`backend/services/pricing-service/pom.xml:32`, `V16__audit_entries.sql:6-38`).
   - **Atomic co-write precedent:** `PriceLinesTransaction.price(...)` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/lines/PriceLinesTransaction.java:37-76`) executes pricing, writes the outbox row via `OutboxEventPublisher`, and appends the BC-20 `AuditTrailService` entry inside one `@Transactional(isolation = Isolation.SERIALIZABLE)` boundary. Note that `contract-asset-management/pom.xml` does **not** yet depend on `com.opencrm:audit` and has no `audit_entries` table; adopting it in CAM requires an additive post-`V1_29` migration plus retry handling for `CannotSerializeTransactionException` under concurrent writers (`AuditTrailService.java:25-31`).
   - **Deterministic trace precedent:** `pricing-service`'s `CalculationTrace` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/trace/CalculationTrace.java`) provides a reference shape for versioned calculation traces alongside BC-20 audit entries.

2. **Transactional Outbox & Event Contracts (`backend/libs/common`, ADR-018):**
   - `OutboxEventPublisher` (`backend/libs/common/src/main/java/com/opencrm/common/event/OutboxEventPublisher.java:28-106`) writes events in the caller's database transaction, enforces `EventContractRegistry` `PUBLISHED` status (`:57-61`) and payload class match (`:62-66`), populates envelope correlation/causation/actor metadata (`:70-86`), and supports sharing `domainEventId` with the audit chain (`:53-55`).
   - `EventContractRegistry` (`backend/libs/common/src/main/java/com/opencrm/common/event/EventContractRegistry.java:82-120`) and `KafkaTopics` (`backend/libs/common/src/main/java/com/opencrm/common/event/KafkaTopics.java:12-170`) enforce 1:1 topic-to-contract parity (64 contracts: 58 `PUBLISHED`, 6 `RESERVED` at `f1ab983a`) and single-emitter ownership via `EventContractRegistryTest` and `EventContractFitnessTest` (ADR-018 D5/D9).
   - `OutboxProperties` (`backend/libs/common/src/main/java/com/opencrm/common/event/OutboxProperties.java:14-26`) keeps `opencrm.outbox.relay.enabled = false` by default (ADR-018 D1). CAM already has the outbox and inbox schema (`V1_2__outbox_relay_status_and_leasing.sql`, `V1_3__create_processed_events_inbox.sql`, `V1_4__outbox_event_envelope_columns.sql`, `V1_5__outbox_status_skipped.sql`).

3. **CAM Tenant-Scoped Read, Security & Hashing Patterns (ADR-016, ADR-006):**
   - `CallerTenant` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/security/CallerTenant.java:21-57`) derives tenant strictly from the verified JWT `tid` claim (never header or body), refusing missing/non-GUID `tid` with `403 TENANT_REQUIRED` and hiding cross-tenant rows (`visible()`).
   - Fail-closed endpoint security patterns: `ObligationSecurityConfiguration` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/obligation/ObligationSecurityConfiguration.java:14-26`) and `RenewalOpportunitySecurityConfiguration` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/renewal/RenewalOpportunitySecurityConfiguration.java:12-26`) gate routes to `Admin` while commercial RBAC is undecided; `CamRoleSecurityConfiguration` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/security/CamRoleSecurityConfiguration.java:26-61`) defines the commercial read set (`CPQ.User`, `DealDesk`, `SalesVP`, `CFO`, `Admin`). Note `CallerTenant.java:12-13`: access control is role + tenant only — there is no `account_id` or account-owner JWT claim today.
   - DTO-only REST controllers (`ApiResponse<...>` per ADR-006, token-derived tenant/actor, no premature gateway route): `RenewalOpportunityController` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/renewal/RenewalOpportunityController.java:25-84`) and `ObligationController` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/obligation/ObligationController.java:22-78`).
   - Idempotency & SHA-256 hashing precedents in CAM: `AmendmentOperationReceipt` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/AmendmentOperationReceipt.java`) and `AmendmentEventHasher` (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/events/AmendmentEventHasher.java`).

4. **CAM & Pricing Flyway Migration Tips (Immutable Landed History):**
   - **CAM Flyway tip at `f1ab983a`:** `V1_1__create_contract_tables.sql` through **`V1_29__create_renewal_opportunities.sql`** (`backend/services/contract-asset-management/src/main/resources/db/migration/V1_29__create_renewal_opportunities.sql:1-60`, landed in Wave 03 for `DRG-462`; the previously reserved `V1_16`–`V1_21` band cited in earlier briefs is now landed). **`V1_1..V1_29` are immutable — never edit any landed migration in place.** Any future CAM usage/rating migration must take a strictly additive version **post-`V1_29`**, chosen at build time after `DRG-557` / `DRG-470` slots are assigned.
   - **Pricing-service Flyway tip at `f1ab983a`:** `V1` through **`V19__pricing_products_unit_of_measure.sql`** (immutable `V1..V19`).

---

## 4. Open Questions for Owner Decision (`OQ-471-1`..`OQ-471-7`)

Every row below is **`Status: Proposed`**, unaccepted, owner decision required. Selecting an option on `OQ-471-1`..`OQ-471-6` authorizes **nothing** by itself; `OQ-471-7` contains the explicit implementation release gate.

| ID | Fork | Recommendation (Proposed) | Alternatives | Owner Decision |
| --- | --- | --- | --- | --- |
| **OQ-471-1** | Prerequisite sequencing | Close `DRG-557` (`OQ-557-1..6`), `DRG-337` (dedicated `REQ-usage-tier-rating` + `OQ-337-1..14`, especially `OQ-337-2`/`OQ-337-3`), and `DRG-470` (`OQ-470-1..4` + landed ingestion store) **before** authoring a `DRG-471` implementation brief or product code. | **B.** Build `DRG-471` now against a provisional `RateTier` struct and mocked readings (violates `DEC-003` and `DRG-557` NO-GO; high rework risk). **C.** Combine `DRG-470` + `DRG-471` into one implementation slice after `DRG-557` + `DRG-337` close (larger blast radius, mixes capture and rating concerns). | `Owner decision: ____ (words) at ____ (time)` |
| **OQ-471-2** | Owning service & `RatedUsage` persistence placement | Persist `RatedUsage` (and rating-run ledger) in **`contract-asset-management`** via strictly additive post-`V1_29` Flyway migration(s), co-located with subscriptions, commitment lines, and `DRG-470`'s proposed reading store (ADR-008 single-schema ownership). Rating math runs via a pure/stateless calculator (shared pure rating function or internal `pricing-service` call once ADR-017 is accepted). | **B.** Persist `RatedUsage` in `pricing-service` (breaks co-location with subscriptions/readings and forces cross-schema coupling prohibited by ADR-008). **C.** Stand up a new `usage-service` module (cleanest long-term boundary, highest blast radius: new service, schema, gateway route, CI/deploy plumbing). | `Owner decision: ____ (words) at ____ (time)` |
| **OQ-471-3** | `RateTier` input boundary | Consume the immutable **quoting-time `RateTier` snapshot** defined by `DRG-337` (`OQ-337-3`) and pinned on the activated subscription/commitment line (analogous to `SubscriptionRatePeriod` for ramp schedules). Keep `DRG-471` strictly **separate** from `DRG-569` capacity true-up policy (`OQ1..OQ11`) and `DRG-435` (BC-03-05 adjustment/volume discounts). Never query mutable live price-book tiers at period close. | **B.** Evaluate live `pricing-service` procedures/price-book rules at period-close rating time (breaks determinism and exposes closed contracts to silent retroactive repricing). **C.** Merge metered usage rating into `DRG-569` capacity true-up (conflates metered billing with on-prem capacity true-up policy and reopens `DRG-569` forks). | `Owner decision: ____ (words) at ____ (time)` |
| **OQ-471-4** | Late-arriving usage & frozen-period interaction | Align with `DRG-470` AC3 (readings stored with their own measurement window, never re-dated to arrival time) and `DRG-569`/`DRG-570` / Cluster C (`:503`) freeze semantics: each rating run binds `(periodStart, periodEnd, cutoffAt)` plus a SHA-256 digest of included reading IDs. Once a period rating is finalized/frozen (or `UsageRated` emitted), late-arriving readings for that closed period **never** mutate the existing `RatedUsage` row — they stay excluded from the frozen run and require an explicit superseding/delta adjustment run referencing the prior `ratedUsageId` (mirroring OQ6/RA-26). | **B.** Overwrite `RatedUsage` in place whenever late readings arrive (breaks AC2 determinism, BC-20 immutability, and BC-10 billing idempotency). **C.** Defer late-arrival rules until BC-10 billing exists (leaves AC2 and `DRG-470` AC3 integration undefined). | `Owner decision: ____ (words) at ____ (time)` |
| **OQ-471-5** | Deterministic rating & BC-20 `AuditTrailService` trace schema | Implement pure deterministic rating over pinned inputs with fixed `BigDecimal` arithmetic (explicit tier unit scale, unrounded intermediate bracket math, currency minor-unit `RoundingMode.HALF_UP` matching `pricing-service`). Record a canonical SHA-256 input digest (reading IDs, windows, values, units, `RateTier` schedule version/hash, algorithm version, per-tier breakdown) atomically with `RatedUsage` and a BC-20 `AuditTrailService.append(...)` entry (mirroring `PriceLinesTransaction.java:37-76`, with explicit `CannotSerializeTransactionException` retry handling if CAM adopts `com.opencrm:audit` + `audit_entries`). Replaying identical pinned inputs must yield byte-identical amounts and trace digest. | **B.** Store trace JSON only on a `rated_usage` table column without `AuditTrailService` (misses BC-20 tamper-evident hash chain). **C.** Delegate trace storage solely to `pricing-service` `PricingAuditLog` / `CalculationTrace` (couples BC-09-03 auditability to `pricing-service` even when CAM owns `RatedUsage`). | `Owner decision: ____ (words) at ____ (time)` |
| **OQ-471-6** | `UsageRated` v1 outbox contract & BC-10 handoff | Register a versioned `UsageRated` v1 contract (`EventContractRegistry` + `KafkaTopics`, e.g., `cpq.usage.rated` — exact name locked at implementation) published atomically via `OutboxEventPublisher` (ADR-018 D4/D5/D9), **strictly separate from S6 / `DRG-584`**. Payload carries tenant ID, subscription/commitment line ID, period bounds, metric/unit, total quantity, rated amount, currency, `RateTier` schedule version, rating trace/audit entry ID, and run/idempotency key. Keep `opencrm.outbox.relay.enabled` default **`false`** (`OutboxProperties.java:25`). Ship contract + replay IT with the `DRG-471` slice; BC-10 consumer wires later when BC-10 exists. | **B.** Defer `UsageRated` emission until a BC-10 billing service is created (leaves AC3 unmet). **C.** Fold `UsageRated` into S6 / `DRG-584` (couples to an unauthorized story). | `Owner decision: ____ (words) at ____ (time)` |
| **OQ-471-7** | `GetUsageSummary` read API contract, RBAC & implementation release gate | Expose a DTO-only (`ApiResponse<UsageSummaryDto>`, ADR-006) `GetUsageSummary` read endpoint scoped strictly by verified JWT `tid` (`CallerTenant` / `tenantFromToken()`, ADR-016), gated **fail-closed to `Admin`** initially (matching `ObligationSecurityConfiguration` / `RenewalOpportunitySecurityConfiguration`) or explicitly to CAM's commercial read set (`CPQ.User`, `DealDesk`, `SalesVP`, `CFO`, `Admin` per `CamRoleSecurityConfiguration.java:30`) — noting that account-manager row-level scoping requires a separate ADR-016 claim decision (`CallerTenant.java:12-13`). No gateway route until released. **Explicit Release Gate:** Product code, Flyway migrations, `EventContractRegistry` entries, and gateway routes remain **NO-GO** until upstream prerequisites (`DRG-557`, `DRG-337`, `DRG-470`) land, `OQ-471-1..7` close with owner words + time, and a scoped TDD implementation slice is authorized. | **B.** Expose `GetUsageSummary` with broad/unscoped auth or JPA entity serialization (violates ADR-006 / ADR-016). **C.** Release gateway route and frontend UI in the same first backend slice (increases blast radius before `DRG-470`/`DRG-471` contracts stabilize). | `Owner decision: ____ (words) at ____ (time)` |

### Fork Detail & Rationale

- **`OQ-471-1` (Prerequisite sequencing):** Building `RateUsage` before `DRG-557`, `DRG-337`, and `DRG-470` would force inventing three unaccepted schemas (`CommitmentLine.metric`, `RateTier`, and `UsageRecord`/`MeterReading`) in one downstream story. Keeping the DAG strict guarantees `DRG-471` consumes accepted upstream contracts.  
  *Status:* Proposed. `Owner decision: ____ (words) at ____ (time)`
- **`OQ-471-2` (Service & persistence placement):** CAM already owns `contracts`, `contract_lines`, `subscriptions`, `subscription_rate_periods`, transactional outbox/inbox tables, and is the recommended host for `DRG-470` (`OQ-470-2`). Co-locating `RatedUsage` in CAM post-`V1_29` honors ADR-008 (one schema per service) while allowing rating calculation logic to remain pure and testable.  
  *Status:* Proposed. `Owner decision: ____ (words) at ____ (time)`
- **`OQ-471-3` (`RateTier` input boundary):** Pinning the quoting-time `RateTier` snapshot onto the activated subscription/commitment line ensures period-close rating reproduces the contracted commercial deal regardless of later catalog edits, and preserves the clean separation between `DRG-337` (usage tiers), `DRG-435` (BC-03-05 adjustment tiers), and `DRG-569` (on-prem capacity true-up policy).  
  *Status:* Proposed. `Owner decision: ____ (words) at ____ (time)`
- **`OQ-471-4` (Late-arriving usage & frozen periods):** `DRG-470` AC3 stores late readings with their true measurement window rather than arrival time; `DRG-471` must define whether a finalized period can ever be mutated. Prohibiting in-place mutation of finalized `RatedUsage` rows and requiring an explicit superseding/delta adjustment run preserves AC2 determinism, BC-20 immutability, and BC-10 invoice reconciliation.  
  *Status:* Proposed. `Owner decision: ____ (words) at ____ (time)`
- **`OQ-471-5` (Deterministic rating & BC-20 trace):** Reusing `backend/libs/audit` (`AuditTrailService`) gives `DRG-471` tamper-evident SHA-256 hash chaining out of the box, following the proven `PriceLinesTransaction` pattern (`pricing-service`). Locking `BigDecimal` scale/rounding and canonical input hashing up front prevents penny drift across replays and environments.  
  *Status:* Proposed. `Owner decision: ____ (words) at ____ (time)`
- **`OQ-471-6` (`UsageRated` v1 outbox contract & BC-10 handoff):** Writing `UsageRated` v1 via `OutboxEventPublisher` in the same transaction as `RatedUsage` satisfies ADR-018 D4/D5/D9 and decouples `DRG-471` from both unauthorized S6 (`DRG-584`) and the not-yet-built BC-10 billing service, while respecting the default-off outbox relay hold.  
  *Status:* Proposed. `Owner decision: ____ (words) at ____ (time)`
- **`OQ-471-7` (`GetUsageSummary` contract, RBAC & release gate):** Mirrors CAM's landed ADR-006/ADR-016 pattern (`RenewalOpportunityController`, `ObligationController`, `CamRoleSecurityConfiguration`, `CallerTenant`), explicitly flags the absence of an `account_id`/account-manager JWT claim today, and establishes the mandatory owner release gate before any code or migration starts.  
  *Status:* Proposed. `Owner decision: ____ (words) at ____ (time)`

### Proposed Verification ACs for the Later Implementation Slice (Tests First)

Once upstream prerequisites land and `OQ-471-1..7` close, the authorized implementation slice should prove all four ACs TDD-first:

- **AC1 (`RateUsage` → `RatedUsage`):** Integration test rates ingested `DRG-470` period readings against a pinned `DRG-337` multi-bracket `RateTier` snapshot and asserts persisted `RatedUsage` line/tier breakdown and idempotent re-run behavior for the same `(tenantId, commitmentLineId, periodStart, periodEnd, runKey)`.
- **AC2 (Determinism & BC-20 trace):** Unit + Postgres integration test replays identical pinned inputs and asserts byte-identical `BigDecimal` rated totals, canonical SHA-256 input digest, and an append-only `AuditTrailService` entry whose `verifyChainIntegrity()` passes (and rejects `UPDATE`/`DELETE` at the DB trigger layer).
- **AC3 (`UsageRated` v1 outbox contract):** Contract test (`EventContractRegistryTest`, `EventContractFitnessTest`, unknown-property tolerance test) and transactional outbox replay IT proving one `UsageRated` v1 outbox row is written atomically with `RatedUsage`, with `opencrm.outbox.relay.enabled` remaining `false` by default.
- **AC4 (`GetUsageSummary`):** Controller/security test proving DTO-only `ApiResponse<UsageSummaryDto>` output, strict JWT `tid` scoping (`403 TENANT_REQUIRED` without valid GUID `tid`, cross-tenant rows hidden/404), and configured ADR-016 role enforcement.

---

## 5. Not in This Brief & Non-Adoption Guardrails

- **No implementation artifacts:** Zero Java, TypeScript, SQL/Flyway migrations (`contract-asset-management` `V1_1..V1_29` and `pricing-service` `V1..V19` untouched), `EventContractRegistry` / `KafkaTopics` changes, gateway routes, feature flags, CI workflows, or deploys.
- **No adoption or closure of sibling/upstream forks:** This brief explicitly does **not** adopt, score, or close:
  - `DRG-337` `OQ-337-1..14` (or author/accept `REQ-usage-tier-rating`),
  - `DRG-470` `OQ-470-1..4`,
  - `DRG-557` `OQ-557-1..6` or `OQ-557-IMPL`,
  - `DRG-569` `OQ1..OQ11`,
  - `DRG-570` `OQ1..OQ8`.
- **No reopening of Adopted/Accepted records:** Does **not** reopen Adopted Cluster C disposition cells (`F1..F10`, `G1..G7`, `H1..H5`), Accepted `ADR-023` cells (D-06 ramp hold, D-07 period-quantity ramp tiers, D-09 usage-tier & credit draw-down split), Accepted `ADR-006` / `ADR-008` / `ADR-016` / `ADR-018` / `ADR-035`, or `DEC-003` / `DEC-005` / `DEC-007`.
- **All standing holds preserved (`AGENT.md`, `docs/ARCHITECTURE.md` §17):**
  - Dual-read hold (`approvals.legacy-local-read-enabled` unchanged),
  - Jev hold (`opencrm.jev.*.enabled` remains `false`),
  - Ramp hold (`opencrm.pricing.ramp.enabled: false`, `opencrm.pricing.metrics.acv-version: legacy`; no invented `opencrm.pricing.usage*` flag),
  - Outbox relay hold (`opencrm.outbox.relay.enabled: false`),
  - CAM S4 / asset holds (`opencrm.assets.legacy-acceptance-write-enabled: false`, `opencrm.assets.effective-activation.enabled: false`),
  - S6 / `DRG-584` hold, parked self-report workflow (`PL-1..PL-5` / `DRG-587`), and frontend NgRx hold.
- **Linear status unchanged:** `DRG-471` remains in **`Backlog`**. Only owner `drg` changes Linear status.
- **Tooling & GitNexus disclosure:** This is a docs-only new file editing zero production or test symbols. `.gitnexus/` is absent in this isolated worktree, so codebase verification at `f1ab983a` relies on direct `rg` searches and source reads (`risk: UNKNOWN` for graph blast radius — not a clean graph check). Any future code PR implementing `DRG-471` **must** run live GitNexus `impact` and `detect_changes` on an indexed checkout before editing or committing.
