# Requirement Specification: Amendment Pricing & Proration (`[Pricing F4]`)

**ID:** REQ-PRC-F4  
**Story:** `DRG-1031` (`[Pricing F4]` Amendment Pricing & Proration)  
**Grounded Base SHA:** `6813e1dc` (`factory/20261207-123040/integration`, including Wave 39 `W39.2` commit `04e9ba57`)  
**Status:** `Proposed (shipped evaluator documented from code on 6813e1dc; AM-1 NEEDS_OWNER (drg only))`  
**Related:** `DRG-550` (`RA-16`), `DRG-542`, `DRG-1007`, [NFR-pricing-shared.md](./NFR-pricing-shared.md), [REQ-price-ramping.md](./REQ-price-ramping.md), [REQ-pricing-multicurrency-fx.md](./REQ-pricing-multicurrency-fx.md), [drg-1025-pricing-approver-threshold-matrix.md](../plans/drg-1025-pricing-approver-threshold-matrix.md).

> **Honest Disclosures (`6813e1dc`):**
> - **Notion MCP:** Live Notion MCP sync returned `401 unauthorized` during Sprint 2; this repository file is the authoritative versioned requirement specification until Notion credentials are restored by the owner (`drg`).
> - **GitNexus:** `.gitnexus/` is absent in this isolated worker checkout (`GITNEXUS_ABSENT`); every `path:line` citation below was verified directly against `git show 6813e1dc:<path>`.
> - **Standing Holds Preserved:** Authorizes zero runtime flag changes (`opencrm.pricing.ramp.enabled=false`, `opencrm.jev.*.enabled=false`, `approvals.legacy-local-read-enabled=true`, and `DRG-560` submitter/decider allowlists remain default-empty).

---

## 1. Purpose & Scope

Amendment pricing deterministically evaluates the price of a mid-term quantity change on an active subscription or contract line under a closed 3-mode policy, applies day-stub proration, computes optional downsell credits and explicit termination fees, enforces fail-closed override governance, and emits a reproducible SHA-256 `traceDigest`.

- **In Scope:**
  - Pricing of a mid-term quantity change by closed 3-mode policy (`RETAIN_CONTRACTED` default, `LIST`, `OVERRIDE`).
  - Day-stub proration (`remainingDays / billingPeriodDays`), recurring downsell credit policy (`NO_CREDIT` default, `PRORATED_CREDIT`), and termination fee policy (`NO_FEE` default, `EXPLICIT_FEE`).
  - Negative `ONE_TIME` charge refusal, fail-closed `DRG-1007` `approvalRef` verification for `OVERRIDE`, ISO 4217 currency rounding (`CurrencyRounding`), and canonical SHA-256 `traceDigest`.
- **Out of Scope:**
  - Ramp amendments (multi-period ramp schedules are governed separately under [REQ-price-ramping.md](./REQ-price-ramping.md)).
  - Downstream billing, invoicing, credit-memo ledgering, and ERP synchronization.

---

## 2. As-Built Architecture & Shipped Formula (`6813e1dc`)

| Component | Responsibility | Grounded Anchor (`6813e1dc`) |
|---|---|---|
| `AmendmentPricePolicyController` | Stateless REST endpoint `POST /api/v1/pricing/amendments/evaluate`; extracts `tid` from verified JWT (`extractTenantFromToken`) and maps unreadable JSON to HTTP `400 MALFORMED_REQUEST` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyController.java:32-62` |
| `AmendmentPricePolicySecurityConfiguration` | Single-chain `OpenCrmSecurityCustomizer` permitting `CPQ.User`, `DealDesk`, `SalesVP`, `CFO`, `Admin`, `Internal.Invoke` on `POST /evaluate` and `Admin`-only on any other subpath | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicySecurityConfiguration.java:24-48` |
| `AmendmentPricePolicyDtos` | Closed enums `AmendmentPriceMode` (`RETAIN_CONTRACTED`, `LIST`, `OVERRIDE`), `ChargeType` (`RECURRING`, `ONE_TIME`), `CreditPolicy` (`NO_CREDIT`, `PRORATED_CREDIT`), `TerminationFeePolicy` (`NO_FEE`, `EXPLICIT_FEE`), plus request/response/evidence records | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyDtos.java:18-106` |
| `AmendmentPricePolicyService` | Pure deterministic evaluator implementing mode resolution, day-stub proration, credit/fee arithmetic, `DRG-1007` fail-closed `approvalRef` verification, ISO 4217 rounding, and SHA-256 `traceDigest` | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:41-490` |
| `ApprovalRefVerifier` / `RestApprovalRefVerifier` | `DRG-1007` fail-closed REST client calling `approval-routing` `GET /api/v1/approvals/internal/verify?ref={ref}&tenantId={tenantId}` with app-only service token (`OutboundAuth`) | `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/ApprovalRefVerifier.java:11-60`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/RestApprovalRefVerifier.java:27-139` |
| `AmendmentPricePolicyAcceptanceCriteriaTest` | Dedicated unit regression suite verifying `AC-AM-1` through `AC-AM-6` against shipped evaluator behavior | `backend/services/pricing-service/src/test/java/com/opencrm/pricing/amendment/AmendmentPricePolicyAcceptanceCriteriaTest.java:29-435` |

### 2.1 Shipped Formula & Evaluation Rules (`6813e1dc`)

1. **Defaults (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:122-129`):**
   - `priceMode` defaults to `RETAIN_CONTRACTED`.
   - `chargeType` defaults to `RECURRING`.
   - `creditPolicy` defaults to `NO_CREDIT`.
   - `terminationFeePolicy` defaults to `NO_FEE`.
2. **Unit Price Resolution (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:146-243`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:409-411`):**
   - Effective unit price is normalized to **scale 4 (`RoundingMode.HALF_UP`)** (`unitScale`).
   - `RETAIN_CONTRACTED`: requires `contractedUnitPrice != null && >= 0`, else `422 CONTRACTED_RATE_REQUIRED` (`147-153`).
   - `LIST`: requires active `PriceBookAsOfClient`, `effectiveDate`, and `productExternalId`, validates currency (`PRICEBOOK_CURRENCY_MISMATCH`), region (`PRICEBOOK_REGION_MISMATCH`), active flag (`PRICEBOOK_INACTIVE`), `priceBookId`, and `effectiveDate`, and fails closed with `422 UNRESOLVED_BASIS` on miss or transport error — never falling back to `contractedUnitPrice` (`154-212`).
   - `OVERRIDE`: requires `legalOverridePermitted == true` (`422 OVERRIDE_LEGAL_PERMISSION_REQUIRED`, `214-218`), all V14 evidence fields (`overrideActor`, `overrideReasonCode`, `overrideValue`, `approvalRef` -> `422 OVERRIDE_V14_FIELDS_REQUIRED`, `219-233`), and fail-closed `DRG-1007` verification of `(approvalRef, tenantId)` (`234`, `325-380`).
3. **Proration Factor & Extended Amount (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:246-253`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:309-323`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:413-415`):**
   - When both `remainingDays` and `billingPeriodDays` are omitted: `prorationFactor = 1.000000`.
   - When supplied (both required; `billingPeriodDays > 0` and `0 <= remainingDays <= billingPeriodDays`, else `422 INVALID_AMENDMENT_PRICE_INPUT`):
     ```text
     factor = remainingDays / billingPeriodDays   (scale 6, RoundingMode.HALF_UP)
     rawExtended = round_currency(unit(scale 4) * quantity * factor)   (MathContext.DECIMAL128, rounded once via CurrencyRounding)
     ```
4. **Credit & Termination Fee Application (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:260-279`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:382-394`):**
   - Credit applies **only** when `rawExtended < 0` (recurring downsell; negative `ONE_TIME` is forbidden at `135-138`, `227-231`, `255-258`).
   - If `rawExtended < 0` and `creditPolicy == NO_CREDIT`: `grossAmount = 0`, `creditAmount = 0`, `netAmount = terminationFeeAmount`.
   - If `rawExtended < 0` and `creditPolicy == PRORATED_CREDIT`: `grossAmount = 0`, `creditAmount = |rawExtended|`, `netAmount = rawExtended + terminationFeeAmount`.
   - If `rawExtended >= 0`: `grossAmount = rawExtended`, `creditAmount = 0`, `netAmount = grossAmount + terminationFeeAmount`.
   - `EXPLICIT_FEE` requires `explicitTerminationFee != null && >= 0` (`389-393`), else `422 INVALID_AMENDMENT_PRICE_INPUT`.
5. **Determinism (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:281-285`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:433-489`):**
   - Every evaluation emits a canonical `sha256:` `traceDigest` over all inputs, resolved price book metadata, proration bounds, rounded monetary outputs, and `OverrideEvidence`.

### 2.2 Known Cross-Service Proration Conflict (`DRG-542` vs. `QuoteContinuationPolicy`)

There is an explicit proration-basis conflict tracked under **`DRG-542`** between `pricing-service` and `quote-service`:

- **`pricing-service` (`AmendmentPricePolicyService`):** Evaluates a single **day-ratio proration factor** `remainingDays / billingPeriodDays` at scale 6 `HALF_UP` across the supplied billing period (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:248-253`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:309-323`).
- **`quote-service` (`QuoteContinuationPolicy`):** Splits mid-term amendments/additions into a **single day-prorated initial billing-month stub** (`(ChronoUnit.DAYS.between(effective, end) + 1) / (ChronoUnit.DAYS.between(billingStart, end) + 1)` applied to `netMonthly`, rounded to scale 2 `HALF_UP`) plus **whole remaining calendar months** for both multi-line `ADD` (`backend/services/quote-service/src/main/java/com/opencrm/quote/quote/QuoteContinuationPolicy.java:253-294`) and single-line `plan` (`backend/services/quote-service/src/main/java/com/opencrm/quote/quote/QuoteContinuationPolicy.java:423-458`).

Harmonizing these two models is blocked on **`AM-1` (Owner Decision 5)** in `§4` below; neither service's proration basis may be unilaterally altered before `drg` decides.

---

## 3. Acceptance Criteria (`AC-AM-1..6`)

### `AC-AM-1` — Prorated Add-On with `RETAIN_CONTRACTED` Default (Landed & Tested)
- **Inputs:** `currencyCode = "USD"`, `priceMode = null` (`RETAIN_CONTRACTED`), `chargeType = null` (`RECURRING`), `contractedUnitPrice = 120.00`, `quantity = +10`, `remainingDays = 92`, `billingPeriodDays = 365`, `creditPolicy = null` (`NO_CREDIT`), `terminationFeePolicy = null` (`NO_FEE`).
- **Expected Outputs:** `prorationFactor = 0.252055` (scale 6 `HALF_UP`), `grossAmount = 302.47` (rounded once to USD 2 decimals), `creditAmount = 0.00`, `terminationFeeAmount = 0.00`, `netAmount = 302.47`, non-empty `sha256:` `traceDigest`.
- **Verification Anchors (`6813e1dc`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:248-279`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/amendment/AmendmentPricePolicyAcceptanceCriteriaTest.java:38-75` (`AcAm1ProratedAddOn#proratedAddOnMatchesExactWorkedFigures`).

### `AC-AM-2` — Recurring Downsell with `PRORATED_CREDIT` and Optional `EXPLICIT_FEE` (Landed & Tested)
- **Inputs:** `currencyCode = "USD"`, `contractedUnitPrice = 120.00`, `quantity = -4`, `remainingDays = 92`, `billingPeriodDays = 365`, `creditPolicy = PRORATED_CREDIT`.
- **Expected Outputs:**
  - With `NO_FEE`: `prorationFactor = 0.252055`, `grossAmount = 0.00`, `creditAmount = 120.99`, `terminationFeeAmount = 0.00`, `netAmount = -120.99`.
  - With `EXPLICIT_FEE` `50.00`: `grossAmount = 0.00`, `creditAmount = 120.99`, `terminationFeeAmount = 50.00`, `netAmount = -70.99`.
- **Verification Anchors (`6813e1dc`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:263-275`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/amendment/AmendmentPricePolicyAcceptanceCriteriaTest.java:77-126` (`AcAm2ProratedCredit#proratedCreditWithAndWithoutExplicitFee`).

### `AC-AM-3` — Recurring Downsell with Default `NO_CREDIT` and `EXPLICIT_FEE` (Landed & Tested)
- **Inputs:** `currencyCode = "USD"`, `contractedUnitPrice = 120.00`, `quantity = -4`, `remainingDays = 92`, `billingPeriodDays = 365`, `creditPolicy = null` (defaults to `NO_CREDIT`), `terminationFeePolicy = EXPLICIT_FEE`, `explicitTerminationFee = 50.00`.
- **Expected Outputs:** `creditPolicy = NO_CREDIT`, `grossAmount = 0.00`, `creditAmount = 0.00`, `terminationFeeAmount = 50.00`, `netAmount = 50.00`.
- **Verification Anchors (`6813e1dc`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:126-129`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:268-271`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/amendment/AmendmentPricePolicyAcceptanceCriteriaTest.java:128-157` (`AcAm3NoCreditDefault#noCreditDefaultYieldsZeroCreditAndPositiveFeeNet`).

### `AC-AM-4` — Fail-Closed Basis Checks for `LIST` and `RETAIN_CONTRACTED` (Landed & Tested)
- **Requirement:**
  1. Mode `LIST` when `PriceBookAsOfClient` cannot resolve a unique matching basis MUST fail closed with `HTTP 422` (`UNRESOLVED_BASIS`) and NEVER fall back to `contractedUnitPrice`.
  2. Mode `RETAIN_CONTRACTED` when `contractedUnitPrice` is absent or negative MUST fail closed with `HTTP 422` (`CONTRACTED_RATE_REQUIRED`).
- **Verification Anchors (`6813e1dc`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:147-185`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/amendment/AmendmentPricePolicyAcceptanceCriteriaTest.java:159-221` (`AcAm4FailClosedBasis#listModeFailsClosedWhenPriceBookUnresolved`, `#retainContractedFailsClosedWithoutContractedPrice`).

### `AC-AM-5` — `OVERRIDE` Mode Legal Permission, V14 Evidence & `DRG-1007` Fail-Closed `approvalRef` Verification (Landed & Tested; Granular Error Codes Noted)
- **Requirement:**
  1. Mode `OVERRIDE` without `legalOverridePermitted = true` MUST fail closed with `HTTP 422` (`OVERRIDE_LEGAL_PERMISSION_REQUIRED`).
  2. Mode `OVERRIDE` missing any of `overrideActor`, `overrideReasonCode`, `overrideValue`, or `approvalRef` MUST fail closed with `HTTP 422` (`OVERRIDE_V14_FIELDS_REQUIRED`).
  3. Mode `OVERRIDE` with an `approvalRef` that does not verify as `APPROVED` for the caller's tenant MUST fail closed with `HTTP 422` (conceptually `APPROVAL_REF_INVALID` in the draft acceptance criterion; see exact shipped `DRG-1007` error codes below).
- **Exact Shipped `DRG-1007` Error-Code & Wire-Contract Detail (`6813e1dc`):**
  - `AmendmentPricePolicyService` emits granular HTTP `422` error codes rather than a single generic `APPROVAL_REF_INVALID` constant (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:52-57`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:325-380`):
    - `OVERRIDE_APPROVAL_TENANT_REQUIRED` (missing/blank caller `tenantId`)
    - `APPROVAL_REF_NOT_FOUND` (reference unknown in `approval-routing`)
    - `APPROVAL_REF_TENANT_MISMATCH` (reference belongs to another tenant)
    - `APPROVAL_REF_NOT_APPROVED` (e.g., `PENDING` or `REJECTED`)
    - `APPROVAL_REF_SUPERSEDED` (reference superseded by a newer revision)
    - `APPROVAL_VERIFIER_UNAVAILABLE` (missing verifier bean, transport error, or invalid verifier payload)
  - `ApprovalRefVerifier.verify(String approvalRef, String tenantId)` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/ApprovalRefVerifier.java:11-14`) calls `GET /api/v1/approvals/internal/verify?ref={ref}&tenantId={tenantId}` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/RestApprovalRefVerifier.java:31`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/RestApprovalRefVerifier.java:88-95`) verifying tenant + `APPROVED` status; `AmendmentPricePolicyRequest` (`backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyDtos.java:50-74`) does not currently carry a `quoteId` field for quote-id binding.
- **Verification Anchors (`6813e1dc`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:213-241`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:325-380`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/amendment/AmendmentPricePolicyAcceptanceCriteriaTest.java:223-319` (`AcAm5OverrideGuardrails#overrideWithoutLegalPermissionRejected`, `#overrideMissingAnyV14FieldRejected`, `#overrideApprovalRefMustVerifyApprovedForSameTenant`).

### `AC-AM-6` — Negative `ONE_TIME` Refusal & Proration Bounds Guard (Landed & Tested)
- **Requirement:**
  1. `ONE_TIME` charge with negative quantity or negative `overrideValue` MUST fail closed with `HTTP 422` (`NEGATIVE_ONE_TIME_FORBIDDEN`).
  2. `remainingDays` outside `0..billingPeriodDays`, `billingPeriodDays <= 0`, or supplying only one of `remainingDays`/`billingPeriodDays` MUST fail closed with `HTTP 422` (`INVALID_AMENDMENT_PRICE_INPUT`); boundary values `0/365` (`factor = 0.000000`) and `365/365` (`factor = 1.000000`) are valid.
- **Verification Anchors (`6813e1dc`):** `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:135-138`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:227-231`, `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:309-323`; `backend/services/pricing-service/src/test/java/com/opencrm/pricing/amendment/AmendmentPricePolicyAcceptanceCriteriaTest.java:321-390` (`AcAm6OneTimeAndProrationBounds#negativeOneTimeForbidden`, `#invalidProrationBoundsRejected`).

---

## 4. Explicit Unresolved Owner Decisions — `NEEDS_OWNER (drg only)`

Per `DEC-034` / `DEC-030` (strict non-invention rule), the following decision remains **strictly UNRESOLVED** and MUST be decided exclusively by **`drg`**:

### `AM-1` (Decision 5) — Proration Day Basis (`Day` vs. `Month` / `Monthly+Daily`) (`NEEDS_OWNER (drg only)`)
- **Question:** Which canonical proration basis governs mid-term amendments across `pricing-service` and `quote-service`?
  1. **`Day` basis (shipped `pricing-service` today):** `remainingDays / billingPeriodDays` at scale 6 `HALF_UP` (matches Salesforce CPQ `"Day"`, with `366` in a leap full term; `backend/services/pricing-service/src/main/java/com/opencrm/pricing/amendment/AmendmentPricePolicyService.java:309-323`).
  2. **`Month` or `Monthly+Daily` basis (resolves `DRG-542`):** Calendar whole remaining months plus a day-prorated initial partial billing-month stub (matches `QuoteContinuationPolicy` at `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/QuoteContinuationPolicy.java:267-294` and `backend/services/quote-service/src/main/java/com/opencrm/quote/quote/QuoteContinuationPolicy.java:433-458`).
- **Additional `AC-AM-5` Alignment Note for `drg`:** Confirm whether the granular `DRG-1007` error codes (`APPROVAL_REF_NOT_FOUND`, `APPROVAL_REF_TENANT_MISMATCH`, `APPROVAL_REF_NOT_APPROVED`, `APPROVAL_REF_SUPERSEDED`, `APPROVAL_VERIFIER_UNAVAILABLE`) are the final API contract or should be collapsed to `APPROVAL_REF_INVALID`, and whether optional/required `quoteId` binding should be added to `AmendmentPricePolicyRequest` and `GET /api/v1/approvals/internal/verify`.
- **Disposition:** **`UNRESOLVED — NEEDS_OWNER (drg only)`**. Zero production proration behavior was altered.
