# Requirement Specification: Dealer / Partner Price Lists (`[Pricing F8]`)

**ID:** REQ-PRC-F8  
**Story:** `DRG-1029` (`[Pricing F8]` Pre-Build Requirement Specification for Dealer / Partner Price Lists; paired with `DRG-497`)  
**Grounded Base SHA:** `e03fdd02` (`factory/20261207-123040/integration`)  
**Status:** **`Pre-Build Specification — Blocked on Owner Decision 10 (DL-1 / DRG-497 D1–D6) & Upstream Prerequisites`** (**zero dealer price-list code exists on `main` / `e03fdd02`**; per `DEC-032` non-invention rule, zero dealer code, schema, roles, or floors are authored prior to **`drg`** sign-off).  
**Related:** [drg-497-dealer-price-lists-decision-brief.md](../plans/drg-497-dealer-price-lists-decision-brief.md), [NFR-pricing-shared.md](./NFR-pricing-shared.md), [REQ-pricing-waterfall-stacking.md](./REQ-pricing-waterfall-stacking.md), [REQ-pricing-contracted-policy.md](./REQ-pricing-contracted-policy.md), [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md).

> **Honest Disclosures (`e03fdd02`):**
> - **Zero Dealer Code on `main` (`e03fdd02`):** Verified directly against [drg-497-dealer-price-lists-decision-brief.md](../plans/drg-497-dealer-price-lists-decision-brief.md) (`docs/plans/drg-497-dealer-price-lists-decision-brief.md:15-50`) — no `PartnerAccount`, no dealer tier entity, no dealer price-list repository/endpoint, and no dealer floor rule exist in `pricing-service`, `crm-service`, `quote-service`, or `approval-routing` on `e03fdd02`.
> - **Notion MCP:** Live Notion MCP sync returned `401 unauthorized` during Sprint 2; this repository file is the authoritative pre-build specification until Notion credentials are restored by the owner (`drg`).
> - **GitNexus:** `.gitnexus/` is absent in this isolated worker checkout (`GITNEXUS_ABSENT`); every `path:line` citation below was verified directly against `git show e03fdd02:<path>`.
> - **Standing Holds Preserved:** Authorizes zero runtime flag changes (`opencrm.pricing.ramp.enabled=false`, `opencrm.jev.*.enabled=false`, `approvals.legacy-local-read-enabled=true`).

---

## 1. Purpose & Scope

Dealer / partner price lists (`DRG-497` / `DRG-1029`) will govern wholesale/reseller pricing for channel partners once partner-channel domain prerequisites and product-architecture forks (`D1`–`D6`) are decided by the owner (`drg`).

This pre-build specification:
1. Confirms the **exact current repository baseline (`e03fdd02`)** — zero dealer code exists on `main`, and reusable generic primitives (`PriceBook` / `ContractedPrice` / `PricingStages` / `NFR-pricing-shared.md`) are identified cleanly without prematurely coupling them.
2. Defines **testable pre-build acceptance criteria (`AC-DL-1..5`)** that any future implementation PR MUST satisfy once `drg` resolves Owner Decision 10 (`DL-1` / `DRG-497` forks `D1`–`D6`).
3. Preserves all architectural forks, dealer floor rules, and cross-context prerequisites explicitly as **`NEEDS_OWNER (drg only)`**.

---

## 2. Repository Baseline & Reusable Primitives (`e03fdd02`)

| Area | Current State on `e03fdd02` | Grounded Anchor (`e03fdd02`) |
|---|---|---|
| Dealer / Partner Price Lists (`DRG-497`) | **Not implemented (0 code files, 0 migrations, 0 endpoints)**; decision brief documents why code is held pending `D1`–`D6` and upstream partner domain (`DRG-496`) | `docs/plans/drg-497-dealer-price-lists-decision-brief.md:15-50`, `docs/plans/drg-497-dealer-price-lists-decision-brief.md:52-61` |
| Dealer Below-Floor Approval Trigger (F13) | **Not implemented**; tracked as F13 Trigger #9 blocked on `DRG-497` / `DRG-496` | `docs/plans/drg-1025-pricing-approver-threshold-matrix.md:40` |
| Generic Waterfall Engine (`PricingStages`) | Reusable 5-stage deterministic `BigDecimal` pipeline (`LIST_PRICE`, `CONTRACTED_PRICE`, `TIER_VOLUME`, `ADJUSTMENTS`, `MARGIN_GUIDANCE`) — has no dealer stage yet | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/ProcedureStageType.java:4-9`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:30-38` |
| Effective-Dated Price Precedence Pattern (`ContractedPriceService`) | Reusable pattern for append-only scale-6 effective-dated windows with `HTTP 409` overlap rejection and strict currency isolation | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/contracted/ContractedPriceService.java:28-51`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/contracted/ContractedPriceService.java:105-140` |
| Shared Pricing NFR Baseline (`NFR-PRC-1..6`) | Mandatory determinism, ISO 4217 `CurrencyRounding`, single-chain RBAC, immutable audit trace, and fail-closed semantics for any future dealer pricing path | `docs/backlog/NFR-pricing-shared.md:39-122`, `docs/backlog/NFR-pricing-shared.md:140-157` |

---

## 3. Pre-Build Target Acceptance Criteria (`AC-DL-1..5` — All Blocked on `DL-1` / Owner Decision 10)

> **Implementation Gate:** None of `AC-DL-1..5` may be coded until `drg` signs off Owner Decision 10 (`DL-1` / `DRG-497` forks `D1`–`D6`) and upstream partner identity prerequisites (`DRG-496` `PartnerAccount` / `BC-18` `DRG-314` if selected) are landed.

### `AC-DL-1` — Authoritative Dealer Price Model (`DL-1`: Model A vs Model B) (`NEEDS_OWNER (drg only)`)
- **Pre-Build Requirement:** Once `drg` selects **Model A** (dedicated wholesale/dealer `PriceBook` per partner or dealer tier) vs. **Model B** (percentage discount schedule / multiplier off standard list `PriceBook` keyed by dealer tier), the dealer price resolver MUST resolve effective-dated dealer unit prices in `BigDecimal` (`scale 6` intermediate, ISO 4217 `CurrencyRounding` at line total) with fail-closed `409` overlap rejection on validity windows and `422` / `404` on unresolved partner/product/currency (never silently falling back to retail list price unless explicitly permitted by `D2`).
- **Brief Anchor (`e03fdd02`):** `docs/plans/drg-497-dealer-price-lists-decision-brief.md:52-61`.

### `AC-DL-2` — Deterministic Precedence Against List, Contracted & Promotional Pricing (`NEEDS_OWNER (drg only)`)
- **Pre-Build Requirement:** The waterfall MUST enforce the owner-approved precedence order among (a) partner-specific contracted/SPA price, (b) dealer tier price list, (c) retail list price, and (d) volume tiers / promotional adjustments (aligned with `CP-1` in [REQ-pricing-contracted-policy.md](./REQ-pricing-contracted-policy.md) and `R2` in [REQ-pricing-waterfall-stacking.md](./REQ-pricing-waterfall-stacking.md)), recording the winning price source and version in `CalculationTrace` (`NFR-PRC-1`, `NFR-PRC-4`).
- **Brief Anchor (`e03fdd02`):** `docs/plans/drg-497-dealer-price-lists-decision-brief.md:52-61`.

### `AC-DL-3` — Dealer Floor Protection & F13 Approval Coupling (`NEEDS_OWNER (drg only)`)
- **Pre-Build Requirement:** When a dealer quote's net unit price falls below the owner-defined dealer floor (wholesale floor or minimum partner margin per `D5`), the system MUST enforce the owner-selected disposition (hard-stop `BLOCKED` vs. `approval-routing` escalation to an existing Entra role per [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md) `§2` row 9) and write a tamper-evident audit entry on any approved exception.
- **Brief Anchor (`e03fdd02`):** `docs/plans/drg-497-dealer-price-lists-decision-brief.md:52-61`; `docs/plans/drg-1025-pricing-approver-threshold-matrix.md:40`.

### `AC-DL-4` — Multi-Tenant & Partner Isolation (Fail-Closed RBAC) (`NEEDS_OWNER (drg only)`)
- **Pre-Build Requirement:** Every dealer price-list read/write endpoint MUST register explicit rules on `pricing-service`'s single Spring Security chain (`@Bean OpenCrmSecurityCustomizer`), enforce strict tenant isolation AND partner-scope isolation (Partner A MUST NEVER read Partner B's wholesale rates or tier discounts, returning `403`/`404` fail-closed), and never rely on client-supplied `partnerId` without JWT/CRM verification (`NFR-PRC-3`, `ADR-016`).
- **Brief Anchor (`e03fdd02`):** `docs/backlog/NFR-pricing-shared.md:90-103`; `docs/plans/drg-497-dealer-price-lists-decision-brief.md:82-88`.

### `AC-DL-5` — Determinism, Multi-Currency Isolation & Immutable Provenance (`NEEDS_OWNER (drg only)`)
- **Pre-Build Requirement:** Dealer price resolution MUST satisfy `NFR-PRC-1..6` ([NFR-pricing-shared.md](./NFR-pricing-shared.md)): 100-replay byte-identical output and SHA-256 `traceDigest`, strict currency isolation (zero silent FX conversion; aligned with `FX-1`), append-only versioned price-list snapshots so historical quotes replay identically, and non-`CASCADE` paired Flyway rollback scripts for any schema migration.
- **Brief Anchor (`e03fdd02`):** `docs/backlog/NFR-pricing-shared.md:39-86`, `docs/backlog/NFR-pricing-shared.md:107-122`.

---

## 4. Explicit Unresolved Owner Decision — `NEEDS_OWNER (drg only)`

Per `DEC-032` (strict non-invention rule), **Owner Decision 10 (`DL-1`)** remains explicitly open and MUST be decided solely by **`drg`** before any dealer price-list code, schema, or API is implemented:

### Owner Decision 10 — `DL-1`: Dealer Price-List Model, Precedence, Floor & Prerequisites (`DRG-497` Forks `D1`–`D6`) (`NEEDS_OWNER (drg only)`)
- **Open Questions (Grounded in `docs/plans/drg-497-dealer-price-lists-decision-brief.md:52-61` and `docs/plans/drg-497-dealer-price-lists-decision-brief.md:82-88`):**
  1. **Model A vs Model B (`D1`):** Are dealer prices stored as independent wholesale `PriceBook` entries (Model A) or derived as dealer-tier discount schedules off the standard list `PriceBook` (Model B)?
  2. **Precedence & Stacking (`D2` / `D3`):** How do dealer price lists interact with customer-specific `ContractedPrice` (`CP-1`), special price authorizations (SPA), volume tiers, and deal-registration incentives (`DRG-498`)?
  3. **Dealer Floor & Governance (`D5`):** Is a dealer floor enforced as a hard block or an approval-routing trigger, and which existing Entra role (`DEAL_DESK`, `SALES_VP`, `CFO`) owns below-floor exceptions?
  4. **Scope & Prerequisites (`D4` / `D6`):** Must `BC-16-01` (`DRG-496` `PartnerAccount` & partner tier assignment) and `BC-18` (`DRG-314` partner portal / external identity scoping) land first, and what currency/geography partitioning applies?
- **Current As-Built State (`e03fdd02`):** **Zero dealer price-list code on `main`.**
- **Disposition:** **`NEEDS_OWNER (drg only)`** — pre-build spec only; zero dealer code, migrations, roles, or floor thresholds invented.
