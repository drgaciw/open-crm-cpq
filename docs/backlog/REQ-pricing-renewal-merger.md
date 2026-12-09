# Requirement Specification: Single Renewal Merger (`[Pricing F7]`)

**ID:** REQ-PRC-F7  
**Story:** `DRG-1033` (`[Pricing F7]` Single Renewal Merger — Accepted ADR D-04 Per-Field Precedence & Caller Unification)  
**Status:** `Proposed (ADR D-04 shipped in pricing-service; CAM & quote-service caller migration + Decision 9 NEEDS_OWNER (drg only))`  
**Grounded Base SHA:** `6813e1dc` (`factory/20261207-123040/integration`, including Wave 39 `W39.2` commit `04e9ba57`)  
**Related:** `DRG-549` (RA-15), `DRG-567` (RA-33), `DRG-568` (RA-34), [adr-renewal-uplift-basis-and-precedence.md](../renewals-amendments/prereq/adr-renewal-uplift-basis-and-precedence.md), [drg-549-renewal-pricing-resolution-design-frame.md](../renewals-amendments/prereq/drg-549-renewal-pricing-resolution-design-frame.md), [NFR-pricing-shared.md](./NFR-pricing-shared.md), [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md).

> **Honest Disclosures (`6813e1dc`):**
> - **Notion MCP:** Live Notion MCP sync returned `401 unauthorized` during Sprint 2; this repository file is the authoritative versioned specification until Notion credentials are restored by the owner (`drg`).
> - **GitNexus:** `.gitnexus/` is absent in this isolated worker checkout (`GITNEXUS_ABSENT`); every `path:line` citation below was verified directly against `git show 6813e1dc:<path>`.
> - **Standing Holds Preserved:** Authorizes zero code, migration, or runtime flag changes (`opencrm.pricing.ramp.enabled=false`, `opencrm.jev.*.enabled=false`, `approvals.legacy-local-read-enabled=true`).

---

## 1. Purpose & Scope

Accepted renewal uplift ADR [adr-renewal-uplift-basis-and-precedence.md](../renewals-amendments/prereq/adr-renewal-uplift-basis-and-precedence.md) (`D-01` through `D-05`) designates `pricing-service` as the **single component** that merges unmerged renewal policy rungs per field and computes the renewal unit price (`docs/renewals-amendments/prereq/adr-renewal-uplift-basis-and-precedence.md:35`, `docs/renewals-amendments/prereq/adr-renewal-uplift-basis-and-precedence.md:104-112`).

This specification:
1. Grounds the **already-shipped ADR D-04 single-merger engine** in `pricing-service` (`RenewalUpliftResolver`, `RenewalResolveService`, `RenewalResolveController`).
2. Documents the **two live divergent merge paths** still running in `contract-asset-management` (`RenewalUpliftCalculator`) and `quote-service` (`AssetRenewalDrafts`) on `6813e1dc`.
3. Defines the **target caller-migration contract** and **testable acceptance criteria `AC-RN-1..6`** (cross-referenced to `W39.2` unit tests).
4. Preserves **Owner Decision 9** (`OD-W03-2` silent `SAME 0%` vs ADR D-04 `UNRESOLVED_RENEWAL_MODE`, plus `549-4` renewal override approver role) explicitly as **`NEEDS_OWNER (drg only)`**.

---

## 2. ADR D-04 Precedence & Live Code Inventory (`6813e1dc`)

### 2.1 Authoritative Single Merger Shipped in `pricing-service` (Zero External Callers on `main`)

| Component | Shipped Behavior on `6813e1dc` | Grounded Anchor (`6813e1dc`) |
|---|---|---|
| `RenewalUpliftResolver` | Pure stateless per-field merger walking `PRECEDENCE = [CLAUSE, LINE, AGREEMENT, ACCOUNT, RULES]`; `RULES` supplies **percent points and `retentionMarker` only** (`allowRules = true` solely on `upliftPercentPoints`, `false` on `mode`, `basis`, caps, floors, `priceAsOf`); fails closed with `UNRESOLVED_RENEWAL_MODE` when no rung sets `mode`, `UNRESOLVED_UPLIFT` when `UPLIFT_PCT` has no percent, `UNRESOLVED_BASIS` when basis/pin is missing, `PRICE_PROTECTION_CONFLICT` when normalized floor (`CEILING` scale 4) exceeds normalized cap (`FLOOR` scale 4), and `RenewalUpliftModeOutOfSliceException` for modes outside `UPLIFT_PCT`/`SAME` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalUpliftResolver.java:21-31`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalUpliftResolver.java:57-137`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalUpliftResolver.java:455-505` |
| `RenewalUpliftResult` | Exposes typed per-field `FieldSource<T>(value, rung, sourceId)` records (`mode`, `basis`, `percentPoints`, `priceAsOf`, `maxIncreasePct`, `notAboveList`, `notBelowExitNet`, `minIncreasePct`, `minUnitAmount`), plus `clauseId`, `appliedRuleOrPolicyId`, `rulesSuppliedPercent`, `explanationCode` (`"RENEWAL_UPLIFT_POLICY"`), and `retentionMarker` (note: typed per-field `FieldSource<T>` fields rather than a single untyped `fieldSources` map) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalUpliftResult.java:10-40`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalUpliftResolver.java:22`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalUpliftResolver.java:306-337` |
| `RenewalResolveService` | Stateless read-only preview service wrapping `RenewalUpliftResolver` + optional `PriceBookAsOfClient`; translates non-`PRICED`/non-`PRICE_PROTECTION_CONFLICT` results to HTTP `422` (`result.resolution().name()`), out-of-slice modes to `422 MODE_OUT_OF_SLICE`, and percent outside `0..100` to `422 VALIDATION_ERROR` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalResolveService.java:17-72` |
| `RenewalResolveController` | Internal endpoint `POST /internal/v1/pricing/renewals/resolve` guarded by `@PreAuthorize("hasAuthority('ROLE_INTERNAL_INVOKE')")`; returns `ApiResponse<RenewalResolveResponse>` (`preview = true`, `apiVersion = "v1"`); **currently zero external production callers on `6813e1dc`** | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalResolveController.java:15-30`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalResolveResponse.java:6-21` |

### 2.2 Live Divergences in `contract-asset-management` & `quote-service` (`6813e1dc`)

| Service & Class | Exact Live Divergence from ADR D-04 (`6813e1dc`) | Grounded Anchor (`6813e1dc`) |
|---|---|---|
| `contract-asset-management` `RenewalUpliftCalculator` | 1. Walks only 3 rungs plus fallback (`LINE -> AGREEMENT -> ACCOUNT -> DEFAULT`); **omits `CLAUSE` and `RULES` rungs entirely**.<br>2. When all three rungs are null, **silently defaults to `mode = SAME`, `upliftPercentPoints = 0.0000`, `upliftPrecedenceLevel = DEFAULT`** citing `OD-W03-2 Option A` instead of returning ADR D-04 `UNRESOLVED_RENEWAL_MODE`.<br>3. Takes `mode` from `rungs.getFirst()` (`primary.policy().getMode()`) rather than falling through if a higher rung omits `mode`, though it does fall through via `firstNonNull(...)` for caps/floors/percent. | `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/renewal/RenewalUpliftCalculator.java:21-24`, `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/renewal/RenewalUpliftCalculator.java:36-39`, `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/renewal/RenewalUpliftCalculator.java:92-120`, `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/renewal/RenewalUpliftCalculator.java:231-256` |
| `quote-service` `AssetRenewalDrafts` | 1. `selectPolicy(List<RenewalPolicyView>)` **picks ONE whole policy record** in `LINE (0) > AGREEMENT (1) > ACCOUNT (2)` order (tie-breaking by highest `policyVersion`) — **discarding lower-rung caps/floors and omitting `CLAUSE` and `RULES` rungs completely**.<br>2. `requireLocalPolicySupport(...)` fails closed with `422 UNRESOLVED_BASIS` whenever any rung carries `maxIncreasePct`, `minIncreasePct`, `minUnitAmount`, `notAboveList`, non-`CONTRACTED_NET` basis, or non-`EFFECTIVE_DATE` `priceAsOf` because `quote-service` has not yet been wired to `POST /internal/v1/pricing/renewals/resolve`.<br>3. `recordDecision(...)` records only a single `policyId` + `mode` per line rather than per-field `FieldSource` attribution. | `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/AssetRenewalDrafts.java:198-206`, `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/AssetRenewalDrafts.java:320-387`, `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/AssetRenewalDrafts.java:504-548` |

### 2.3 Target Single-Merger Migration Contract (Post-Decision-9 Adoption)

Once Owner Decision 9 (`§4`) is resolved by **`drg`**:
1. **Unmerged Rung Forwarding:** Both CAM renewal opportunity creation and `quote-service` asset/continuation renewal drafting (`AssetRenewalDrafts` / `QuoteContinuationService`) MUST collect unmerged rungs (`CLAUSE`, `LINE`, `AGREEMENT`, `ACCOUNT`, and optional `RULES` percent/retention output) and call `POST /internal/v1/pricing/renewals/resolve` using `Internal.Invoke` service auth (ADR D-04 explicitly rules out a shared in-process jar merger: `docs/renewals-amendments/prereq/drg-549-renewal-pricing-resolution-design-frame.md:108-112`).
2. **Per-Field Provenance Persistence:** Callers MUST persist the returned per-field `FieldSource<T>` attributions (`mode`, `basis`, `percentPoints`, `maxIncreasePct`, `notAboveList`, `notBelowExitNet`, `minIncreasePct`, `minUnitAmount`, `priceAsOf`), `clauseId`, `appliedRuleOrPolicyId`, `rulesSuppliedPercent`, `explanationCode`, `retentionMarker`, and normalized bounds inside the `DRG-564`/`DRG-612` commercial decision audit snapshot.
3. **Eliminate Duplicate Merge Logic:** Retire local policy selection in `AssetRenewalDrafts.selectPolicy` and local uplift merging in CAM `RenewalUpliftCalculator` so every renewal path executes one authoritative merger.

---

## 3. Acceptance Criteria (`AC-RN-1..6`)

### `AC-RN-1` — Per-Field 5-Rung Merge & Typed `FieldSource` Attribution
- **Requirement:** Given unmerged rungs across `CLAUSE`, `LINE`, `AGREEMENT`, and `ACCOUNT` where each rung sets different attributes (e.g., `CLAUSE` `mode = UPLIFT_PCT`, `LINE` `percent = 7`, `AGREEMENT` `percent = 4` + `maxIncreasePct = 10`, `ACCOUNT` `mode = SAME` on `exitNet = 100.0000`), the single merger MUST select each field independently from the highest rung that sets it (`mode` from `CLAUSE`, `percentPoints = 7` from `LINE`, `maxIncreasePct = 10` from `AGREEMENT`), resolve `unitPrice = 107.0000` (scale `4`, `HALF_UP`), `capBound.normalized = 110.0000`, `capApplied = null`, `clauseId = "clause-1"`, and `appliedRuleOrPolicyId = "line-1"`.
- **Shipped Coverage (`pricing-service`, `6813e1dc`):** Verified in `backend/services/pricing-service/src/test/java/com/opencrm/pricing/renewal/RenewalUpliftResolverAcceptanceCriteriaTest.java:58-108` (`perFieldMergeAcrossClauseLineAgreementAccount`).
- **Pending Caller Wiring:** CAM `RenewalUpliftCalculator` and `quote-service` `AssetRenewalDrafts` do not yet invoke `POST /internal/v1/pricing/renewals/resolve`.

### `AC-RN-2` — Fail-Closed `UNRESOLVED_RENEWAL_MODE` When No Rung Supplies `mode`
- **Requirement:** When `CLAUSE`, `LINE`, `AGREEMENT`, and `ACCOUNT` all omit `mode` — even if `RULES` carries a `mode` or `upliftPercentPoints` — the merger MUST fail closed with `RenewalUpliftResolution.UNRESOLVED_RENEWAL_MODE` (`unitPrice = null`, `appliedRuleOrPolicyId = null`, HTTP `422 UNRESOLVED_RENEWAL_MODE` on `POST /internal/v1/pricing/renewals/resolve`), NEVER inventing a mode from `RULES`.
- **Shipped Coverage (`pricing-service`, `6813e1dc`):** Verified in `backend/services/pricing-service/src/test/java/com/opencrm/pricing/renewal/RenewalUpliftResolverAcceptanceCriteriaTest.java:110-169` (`noModeFailsClosedWithUnresolvedRenewalMode`).
- **Open Owner Alignment (`Decision 9`):** Reconciling CAM's `OD-W03-2` silent `SAME 0%` fallback (`backend/services/contract-asset-management/src/main/java/com/opencrm/contract/renewal/RenewalUpliftCalculator.java:92-106`) against ADR D-04 `UNRESOLVED_RENEWAL_MODE` is gated on **`NEEDS_OWNER (drg only)`** (`§4`).

### `AC-RN-3` — Fail-Closed `UNRESOLVED_UPLIFT` When `UPLIFT_PCT` Has No Percent
- **Requirement:** When resolved `mode == UPLIFT_PCT` and no rung (including `RULES`) supplies `upliftPercentPoints`, the merger MUST fail closed with `RenewalUpliftResolution.UNRESOLVED_UPLIFT` (`unitPrice = null`, HTTP `422 UNRESOLVED_UPLIFT`), NEVER substituting `0%`.
- **Shipped Coverage (`pricing-service`, `6813e1dc`):** Verified in `backend/services/pricing-service/src/test/java/com/opencrm/pricing/renewal/RenewalUpliftResolverAcceptanceCriteriaTest.java:171-216` (`upliftPctWithoutPercentReturnsUnresolvedUplift`).

### `AC-RN-4` — Lower-Rung Cap / Floor Preservation (No Whole-Record Discard)
- **Requirement:** Setting `mode` and `upliftPercentPoints` on a higher rung (`CLAUSE` or `LINE`) MUST NOT discard a `maxIncreasePct` cap or `minIncreasePct` floor defined on a lower rung (`AGREEMENT` or `ACCOUNT`):
  - `LINE` `UPLIFT_PCT 12%` + `ACCOUNT` `maxIncreasePct = 8%` on `100.0000` -> `unitPrice = 108.0000` with `capApplied.normalized = 108.0000` and `maxIncreasePct.rung = ACCOUNT`.
  - `CLAUSE` `UPLIFT_PCT 2%` + `AGREEMENT` `minIncreasePct = 5%` on `100.0000` -> `unitPrice = 105.0000` with `floorApplied.normalized = 105.0000` and `minIncreasePct.rung = AGREEMENT`.
- **Shipped Coverage (`pricing-service`, `6813e1dc`):** Verified in `backend/services/pricing-service/src/test/java/com/opencrm/pricing/renewal/RenewalUpliftResolverAcceptanceCriteriaTest.java:218-276` (`lowerRungCapAndFloorMergeWithoutWholeRecordDiscard`).
- **Live Gap in `quote-service`:** `AssetRenewalDrafts.selectPolicy` (`backend/services/quote-service/src/main/java/com/opencrm/quote/quote/AssetRenewalDrafts.java:320-345`) currently picks a single whole `RenewalPolicyView` and `requireLocalPolicySupport` rejects caps/floors until migrated to `POST /internal/v1/pricing/renewals/resolve`.

### `AC-RN-5` — `CLAUSE` Beats `LINE` & `RULES` Acts Strictly as Percent-Only Fallback Over HTTP
- **Requirement:** On `POST /internal/v1/pricing/renewals/resolve`:
  1. `CLAUSE` MUST beat `LINE` for `mode`, `upliftPercentPoints`, and `maxIncreasePct` (`CLAUSE` `6%`/`8%` beats `LINE` `SAME`/`15%`/`20%` -> `106.0000`, `rulesSuppliedPercent = false`).
  2. When higher rungs omit `upliftPercentPoints`, `RULES` MUST supply `percentPoints` (`9%` -> `109.0000`, `rulesSuppliedPercent = true`, `explanationCode = "RENEWAL_UPLIFT_POLICY"`, `appliedRuleOrPolicyId = "rule-fallback-1"`, `retentionMarker` preserved) while any `mode`, `maxIncreasePct`, `minIncreasePct`, `basis`, or `priceAsOf` placed on `RULES` is **ignored**.
- **Shipped Coverage (`pricing-service`, `6813e1dc`):** Verified in `backend/services/pricing-service/src/test/java/com/opencrm/pricing/renewal/RenewalUpliftResolverAcceptanceCriteriaTest.java:278-355` (`clauseBeatsLineAndRulesActsAsPercentOnlyFallback`).

### `AC-RN-6` — Explicit Supersession of Legacy `DRG-549` Ticket Precedence Wording
- **Requirement:** The historical `DRG-549` Linear ticket text suggesting `"account > agreement > line"` is **explicitly struck and superseded**. Accepted ADR D-04 (`CLAUSE > LINE > AGREEMENT > ACCOUNT > RULES`, most specific wins, per-field fall-through) is the sole governing precedence order across every service, test, and specification.
- **Grounded Authority (`6813e1dc`):** `docs/renewals-amendments/prereq/adr-renewal-uplift-basis-and-precedence.md:104-112`; `docs/renewals-amendments/prereq/drg-549-renewal-pricing-resolution-design-frame.md:54-68`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalUpliftResolver.java:26-31`.

---

## 4. Explicit Unresolved Owner Decision — `NEEDS_OWNER (drg only)`

Per `DEC-034` (strict non-invention rule), **Owner Decision 9** remains **UNRESOLVED — `drg` decision required** before migrating CAM and `quote-service` callers or enabling renewal `OVERRIDE`:

### Owner Decision 9 — `OD-W03-2` (`SAME 0%`) vs ADR D-04 (`UNRESOLVED_RENEWAL_MODE`) & Renewal Override Role (`549-4`) (`NEEDS_OWNER (drg only)`)
- **Open Questions:**
  1. **Missing-Mode Disposition (`OD-W03-2` vs ADR D-04):** When no renewal policy exists at `CLAUSE`, `LINE`, `AGREEMENT`, or `ACCOUNT`, should **all** renewal paths (including CAM `RenewalUpliftCalculator` and `quote-service` `AssetRenewalDrafts`) adopt:
     - **Option A (ADR D-04 strict fail-closed):** Return `UNRESOLVED_RENEWAL_MODE` (`422`) on every path (requiring explicit renewal policy configuration; matching `backend/services/pricing-service/src/main/java/com/opencrm/pricing/renewal/RenewalUpliftResolver.java:89-91`), OR
     - **Option B (`OD-W03-2` Salesforce CPQ default):** Default silently to `mode = SAME` (`0%` uplift, carrying prior exit net; matching current CAM `backend/services/contract-asset-management/src/main/java/com/opencrm/contract/renewal/RenewalUpliftCalculator.java:92-106`)?
  2. **Renewal `OVERRIDE` Approver Role (`549-4`):** Which existing Entra app role (`DEAL_DESK`, `SALES_VP`, `CFO`) authorizes a renewal `OVERRIDE`, and should renewal `OVERRIDE` reuse the fail-closed V14 evidence + `DRG-1007` `ApprovalRefVerifier` pattern established for amendment overrides (cross-referenced in [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md) `§3` Decision 3 and `docs/renewals-amendments/prereq/drg-549-renewal-pricing-resolution-design-frame.md:44-47`)?
- **Current As-Built State (`6813e1dc`):** `pricing-service` `RenewalUpliftResolver` enforces ADR D-04 (`UNRESOLVED_RENEWAL_MODE`) and refuses `OVERRIDE` with `422 MODE_OUT_OF_SLICE`; CAM `RenewalUpliftCalculator` still defaults to `SAME 0%` under `OD-W03-2 Option A`; `quote-service` `AssetRenewalDrafts` still runs local whole-record selection.
- **Disposition:** **`UNRESOLVED — NEEDS_OWNER (drg only)`** — zero policy choice invented or altered.
