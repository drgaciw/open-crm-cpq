# Requirement Specification: Margin Guidance Bands (`[Pricing F10]`)

**ID:** REQ-PRC-F10  
**Story:** `DRG-1023` (`[Pricing F10]` Margin Guidance — Observe-Only `MARGIN_GUIDANCE` Stage & Guidance Band Resolution)  
**Grounded Base SHA:** `e03fdd02` (`factory/20261207-123040/integration`, including Wave 35 `W35.2` commit `fda4ce1a`)  
**Status:** Implemented & Verified for Observe-Only Contract (`AC-MG-1..6`); **zero `NEEDS_OWNER` blockers on the observe-only contract itself** (`BELOW_FLOOR` approver routing and cost-basis threshold governance sit under `[Pricing F13]` in [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md)).  
**Related:** [NFR-pricing-shared.md](./NFR-pricing-shared.md), [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md), [REQ-pricing-waterfall-stacking.md](./REQ-pricing-waterfall-stacking.md), [ADR-006](../adr/ADR-006-entities-never-at-api-boundary.md), [ADR-016](../adr/ADR-016-identity-authentication-service-trust.md).

> **Honest Disclosures (`e03fdd02`):**
> - **Notion MCP:** Live Notion MCP sync returned `401 unauthorized` during Sprint 2; this repository file is the authoritative versioned requirement specification until Notion credentials are restored by the owner (`drg`).
> - **GitNexus:** `.gitnexus/` is absent in this isolated worker checkout (`GITNEXUS_ABSENT`); every `path:line` citation below was verified directly against `git show e03fdd02:<path>`.
> - **Standing Holds Preserved:** Authorizes zero runtime flag changes (`opencrm.pricing.ramp.enabled=false`, `opencrm.jev.*.enabled=false`, `approvals.legacy-local-read-enabled=true`).

---

## 1. Purpose & Scope

Margin Guidance (`ProcedureStageType.MARGIN_GUIDANCE`) evaluates each priced line's gross margin against an effective-dated, volume-scoped guidance band `(floorPct, targetPct, ceilingPct)` and attaches structured observational `MarginFacts` (`margin`, `position`, `bandSetVersion`) to the waterfall execution result without ever mutating the unit price.

This specification separates:
1. **Observe-Only Guidance Contract (Owned by F10 / `DRG-1023`):** Band persistence, overlap rejection (`HTTP 409`), deterministic scope/volume resolution, margin arithmetic (`scale 4`, `HALF_UP`), inclusive boundary classification, and strict non-mutation of running unit price.
2. **Governance / Approval Routing on Floor Breaches (Owned by F13 / `DRG-1025`):** Optional cost-basis DRL floor routing (`MarginGovernance` / `approval-margin-exception.drl` -> `DEAL_DESK` `MARGIN_BELOW_FLOOR`) and hard-stop `MARGIN_FLOOR` commercial policies in `approval-routing` remain governed by [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md).

---

## 2. As-Built Architecture & Code Grounding (`e03fdd02`)

| Component | Responsibility | Grounded Anchor (`e03fdd02`) |
|---|---|---|
| `ProcedureStageType.MARGIN_GUIDANCE` | Terminal observational waterfall stage enum token | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/ProcedureStageType.java:4-9` |
| `PricingStages.marginGuidance` | Computes `(unitPrice - unitCost) / unitPrice` at `MARGIN_SCALE = 4` (`HALF_UP`), classifies `BandPosition`, emits `Output.unchanged(...)` (never mutates price) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:24-25`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:36`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:103-125` |
| `GuidanceBand` | Persistent entity storing `(segment, productExternalId, volumeFrom, volumeTo, floorPct, targetPct, ceilingPct, effectiveFrom, effectiveTo, bandSetVersion)` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/guidance/GuidanceBand.java:40-74` |
| `GuidanceBandService` | Validates `0 <= floor <= target <= ceiling <= 1`, `[volumeFrom, volumeTo)` half-open & `[effectiveFrom, effectiveTo]` inclusive windows; rejects overlapping same-scope bands with **`HTTP 409 CONFLICT` (`GUIDANCE_BAND_OVERLAP`)** (fixed in Wave 35 `W35.2`); resolves product-specific over segment-wide, then narrowest volume span | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/guidance/GuidanceBandService.java:36-62`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/guidance/GuidanceBandService.java:66-94`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/guidance/GuidanceBandService.java:98-145`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/guidance/GuidanceBandService.java:165-173` |
| `GuidanceBandController` | REST API for recording (`POST /api/v1/pricing/guidance-bands`) and resolving (`GET /api/v1/pricing/guidance-bands/resolve`) guidance bands | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/guidance/GuidanceBandController.java:31-58` |
| `MarginGovernance` (F13 coupling boundary) | Optional cost-basis governance (`MARGIN_BELOW_FLOOR` via `approval-margin-exception.drl`), decoupled from observe-only `PricingStages.marginGuidance` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/margin/MarginGovernance.java:28-29`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/margin/MarginGovernance.java:39-41` |

---

## 3. Functional Requirements & Acceptance Criteria (`AC-MG-1..6`)

### `AC-MG-1` — Deterministic Margin Calculation & Band Classification
- **Requirement:** Given a positive running `unitPrice` and a non-null `unitCost`, `MARGIN_GUIDANCE` MUST compute `margin = (unitPrice - unitCost) / unitPrice` rounded to `4` decimal places (`RoundingMode.HALF_UP`) and classify against `(floorPct, targetPct, ceilingPct)`:
  - `margin < floorPct` -> `BELOW_FLOOR`
  - `floorPct <= margin < targetPct` -> `BELOW_TARGET`
  - `targetPct <= margin <= ceilingPct` -> `WITHIN_BAND`
  - `margin > ceilingPct` -> `ABOVE_CEILING`
- **Worked Reference (`W35.2`):** `unitPrice = 78.66`, `unitCost = 55.00`, band `(0.25, 0.35, 0.50)` -> `margin = (78.66 - 55.00) / 78.66 = 0.3008` -> `BandPosition.BELOW_TARGET` with `bandSetVersion` preserved.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:103-125`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/procedure/WaterfallExecutorTest.java:171-190`.

### `AC-MG-2` — Exact Inclusive Floor & Ceiling Boundary Semantics
- **Requirement:** Band boundary comparisons MUST be inclusive on both floor and ceiling:
  - `margin == floorPct` MUST classify as `BELOW_TARGET` (when `floorPct < targetPct`), NOT `BELOW_FLOOR`.
  - `margin == targetPct` MUST classify as `WITHIN_BAND`.
  - `margin == ceilingPct` MUST classify as `WITHIN_BAND`, NOT `ABOVE_CEILING`.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:116-125`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/procedure/WaterfallExecutorTest.java:192-203`.

### `AC-MG-3` — Scope Precedence & Fail-Closed `HTTP 409` Overlap Rejection
- **Requirement:**
  1. Recording a guidance band whose half-open volume range `[volumeFrom, volumeTo)` AND inclusive effective window `[effectiveFrom, effectiveTo]` overlap an existing live band in the same `(segment, productKey)` scope MUST fail closed with **`HTTP 409 CONFLICT`** and error code `GUIDANCE_BAND_OVERLAP` (both via pre-save service check and on concurrent `DataIntegrityViolationException` from the V14 PostgreSQL exclusion constraint).
  2. Resolution (`getGuidanceBand`) MUST prefer a product-specific band (`GuidanceBandScope.PRODUCT`) over a segment-wide band (`GuidanceBandScope.SEGMENT`), then narrowest volume span, then latest `effectiveFrom`, then highest `id`.
  3. Invalid percentages (`< 0`, `> 1`, or not satisfying `floor <= target <= ceiling`), inverted effective windows (`effectiveTo < effectiveFrom`), or non-increasing volume ranges (`volumeTo <= volumeFrom`) MUST fail closed with `INVALID_GUIDANCE_BAND`.
- **Verification Anchors (`e03fdd02`):**
  - Service & `409` fix: `backend/services/pricing-service/src/main/java/com/opencrm/pricing/guidance/GuidanceBandService.java:38-62`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/guidance/GuidanceBandService.java:66-94`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/guidance/GuidanceBandService.java:165-173`.
  - Unit tests: `backend/services/pricing-service/src/test/java/com/opencrm/pricing/guidance/GuidanceBandServiceTest.java:75-100`, `backend/services/pricing-service/src/test/java/com/opencrm/pricing/guidance/GuidanceBandServiceTest.java:141-194`, `backend/services/pricing-service/src/test/java/com/opencrm/pricing/guidance/GuidanceBandServiceTest.java:218-281`.
  - Docker PostgreSQL 16 API IT (`HTTP 409` overlap proof): `backend/services/pricing-service/src/test/java/com/opencrm/pricing/guidance/GuidanceBandApiIntegrationTest.java:97-135`.

### `AC-MG-4` — Missing Band, Missing Cost, and Zero-Price Guardrails
- **Requirement:**
  1. When `unitCost` is present and `unitPrice > 0` but no guidance band resolves (`inputs.guidance() == null`), `MARGIN_GUIDANCE` MUST still compute and return `MarginFacts(margin, null, null)` without failing the quote.
  2. When `unitCost == null` or `unitPrice == 0`, `MARGIN_GUIDANCE` MUST skip division (preventing `ArithmeticException` / divide-by-zero) and leave `state.margin()` unchanged (`null`).
  3. Direct `GET /api/v1/pricing/guidance-bands/resolve` queries with no matching band MUST return a structured `GuidanceBandResolution.notFound(reason)` explanation rather than fabricating default band thresholds.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:103-114`; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/guidance/GuidanceBandService.java:85-89`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/procedure/WaterfallExecutorTest.java:205-216`.

### `AC-MG-5` — Strict Observe-Only Invariant (Zero Price Mutation)
- **Requirement:** `MARGIN_GUIDANCE` MUST NEVER alter `state.unitPrice()`, MUST emit zero `PriceElement` deltas (`Output.unchanged(...)`), and MUST produce the exact same final `unitPrice` whether `position` is `BELOW_FLOOR`, `BELOW_TARGET`, `WITHIN_BAND`, `ABOVE_CEILING`, or absent.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/procedure/PricingStages.java:102-114`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/procedure/WaterfallExecutorTest.java:218-231`.

### `AC-MG-6` — Shared NFR & F13 Governance Boundary Compliance
- **Requirement:**
  1. All margin guidance operations MUST satisfy `NFR-PRC-1..6` in [NFR-pricing-shared.md](./NFR-pricing-shared.md) (deterministic `BigDecimal`, no floating-point math, explicit RBAC on single Spring Security chain, fail-closed validation, read-only resolution).
  2. Any decision to couple `BandPosition.BELOW_FLOOR` to mandatory approval routing or hard-stop blocking is explicitly out of scope of `MARGIN_GUIDANCE` observe-only execution and MUST be adopted through `[Pricing F13]` ([drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md)) rather than silently mutating `PricingStages.marginGuidance`.
- **Verification Anchors (`e03fdd02`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/margin/MarginGovernance.java:28-29`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/execution/margin/MarginGovernance.java:39-41`; `docs/plans/drg-1025-pricing-approver-threshold-matrix.md:33-34`.

---

## 4. Owner Decisions & Non-Blocking Disposition

- **F10 Observe-Only Contract:** **Zero `NEEDS_OWNER` blockers** remain on `AC-MG-1..6`. All six criteria are implemented in `pricing-service` and covered by unit and Docker PostgreSQL 16 integration tests on `e03fdd02`.
- **Deferred Cross-Feature Governance (`F13`):** Whether `BandPosition.BELOW_FLOOR` should trigger `approval-routing` independently of `CommercialPolicy` (`MARGIN_FLOOR`) and which org-level approver role owns floor exceptions remains explicitly `NEEDS_OWNER (drg only)` in [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md) (`§2` row 2–3 & `§3` Decision 2).
