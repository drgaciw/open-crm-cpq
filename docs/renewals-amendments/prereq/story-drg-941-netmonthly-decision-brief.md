# DRG-941: expected `netMonthly` for document-applied Add, Update, Upgrade and Swap periods (decision brief)

**Status:** Proposed. This is a decision brief for [DRG-947](https://linear.app/drgamtd-workspace/issue/DRG-947), and it unblocks [DRG-941](https://linear.app/drgamtd-workspace/issue/DRG-941). It is not an owner decision and records no acceptance. It authorizes no code, test, migration, flag, data rewrite or deploy. It does not lift `ASSET_LIFECYCLE_HOLD` or any other hold.

`Owner decision: ____ (words) at ____ (time)`

**Date:** 2026-12-05. **Base:** `main` at `f26ed07954b900a4238d66380a5204cffb979119`. **Human gate:** G07 (decision acceptance by drg). The status stays Proposed until drg fills the slot above.

Every code claim below was checked by reading the code at the base sha. None of it was executed. The `file:line` paths are relative to `backend/services/`. `CAM` means `contract-asset-management/src/main/java/com/opencrm/contract/`. `QS` means `quote-service/src/main/java/com/opencrm/quote/`.

## 1. Problem

S4 document apply opens a new rate period for Add, Update, Upgrade and Swap in `DocumentApplyPeriods.open` (`CAM/documents/apply/DocumentApplyPeriods.java:127-155`):

- Unit price comes from the source period when there is one. Otherwise it comes from the document line (`:132`).
- `netMonthly` comes from the source period. Add has no source, so `netMonthly` is null (`:133`, `:63-64`).
- Quantity comes from the document line's `end_qty` (`:145`).
- Provenance is `DOCUMENT_APPLY` (`:148`). The period gets a new `acceptedLineUuid` (`:136`).
- `annualRunRate`, `periodAmount` and `currencyCode` are never set (`:134-149`).

So when an Update, Upgrade or Swap changes the quantity, the new period's `netMonthly` no longer equals unit price × quantity. `DocumentApplyUpdateTest` asserts this today. The source has 100 units at 10.0000 and `netMonthly` 1000.00 (`contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/ApplyFixture.java:232-245`). The opened period has 80 units and keeps 1000.00 (`DocumentApplyUpdateTest.java:36`).

The S4 scope was set in [#685](https://github.com/drgaciw/open-crm-cpq/pull/685): "S4 reprices nothing. No rounding or proration math is added. Update copies the source period's unit price and monthly amount and changes quantity and dates only." The code repeats this in three places:

- `DocumentApplyPeriods.java:17`
- `ApplyLine.java:9`
- `DocumentApplyUpdateTest.java:15`

**Hold context.** A new apply that has asset work is refused with `ASSET_LIFECYCLE_HOLD` (`CAM/documents/apply/DocumentApplyOrchestrator.java:297-299`). This brief does not propose lifting that hold. DRG-941's third AC already requires the issue to be resolved or explicitly deferred before the hold is lifted.

## 2. Where `netMonthly` on a stored period is read

The DRG-941 impact note was written from reading the code, not from tests. This brief corrects two points in it.

| Reader | What it does with a stored period | Effect of a stale value | Effect of a null value |
|---|---|---|---|
| `AcceptedQuoteSubscriptionService.mutate` (`CAM/service/AcceptedQuoteSubscriptionService.java:203-204`) | Requires quantity, net unit price and `netMonthly` to be **non-null** on every source period | **Passes.** Only nulls are checked. | Rejected: "Source subscription lacks known accepted unit and quantity rates". If no line names a source, sources are picked by date coverage (`:196-198`). A null Add period then blocks **any** later typed change or renewal that covers its dates, not only one that targets it. |
| `AcceptedRampValidator` (`CAM/service/AcceptedRampValidator.java:119-120`, `:204`) | Checks `money(unit × qty) == netMonthly` on the **incoming quote event's** periods only. It never reads stored source periods. | No direct effect. DRG-941's wording ("enforces that match") is about the invariant, not about a check on stored rows. | No direct effect |
| `QuoteContinuationPolicy` (`QS/quote/QuoteContinuationPolicy.java:39-49`) | Reads the stored schedule. It first refuses any line whose provenance is not `ACCEPTED_PRICED` (`:39`). It then refuses any period where `money(unit × qty) != netMonthly` (`:44-49`). | Would fail `:44-49`, but `:39` refuses `DOCUMENT_APPLY` lines first | Refused at `:39` |
| `SubscriptionRateApplyService.applyLocked` (`CAM/service/SubscriptionRateApplyService.java:55-65`) | Publishes `RAMP_APPLIED_V1` with the period's `netMonthly` and ARR (`:55-58`). It then recomputes subscription MRR from `netMonthly` (`:62-63`) and ARR from `annualRunRate` (`:64-65`), dropping nulls. | MRR is overstated (Update 100→80: by 200.00) | The period is left out of MRR |
| `RampScheduleService.map` (`CAM/service/RampScheduleService.java:80`, `:84`) | Sums active and exit MRR, treating null as zero | Overstated | Understated |

Document-applied rows are due for `applyLocked`, because `applied` defaults to false (`CAM/domain/SubscriptionRatePeriod.java:56`) and `open()` does not set it.

**The quote-driven path is refused under every option.** The opened period is its own schedule line with `DOCUMENT_APPLY` provenance, so `QuoteContinuationPolicy:39` refuses it before any amount check. No `netMonthly` option in this brief makes "a quote-driven change after a document-applied Add and Update" succeed. Quotes with a target subscription go through `QuoteContinuationService.validate` (`QS/quote/QuoteService.java:1066-1069`). The only producer of `subscriptionChange` found is `QuoteAcceptedKafkaEventFactory` (`QS/quote/QuoteAcceptedKafkaEventFactory.java:90-101`). This pass did not trace whether every accept path calls `validate`. Whether `DOCUMENT_APPLY` lines should be admitted is open question OQ-941-3. This brief does not propose it.

## 3. Existing rounding conventions

- `net_monthly` is `DECIMAL(19,2) CHECK (net_monthly >= 0)` (`contract-asset-management/src/main/resources/db/migration/V1_6__subscription_rate_schedule.sql:27`). `net_unit_price` and `quantity` are `DECIMAL(19,4)` (`:25-26`).
- Money in CAM is `setScale(2, RoundingMode.HALF_UP)` (`AcceptedRampValidator.java:302`). It is used for `unit × qty` at `:119` and `:204`.
- The quote side uses the same rule: `money(unit × qty)` at `QuoteContinuationPolicy.java:47` and `:95`.
- Partial-interval amounts use an inclusive actual-day ratio, divided at scale 2 HALF_UP (`AcceptedRampValidator.java:205-209`, `QuoteContinuationPolicy.java:96-97`). They go in `periodAmount`. `netMonthly` stays the full monthly rate (`AcceptedRampValidator.java:204`, `:214`).
- Pricing uses the same rule (`pricing-service/src/main/java/com/opencrm/pricing/execution/PricingExecutionService.java:463`).

## 4. Options

All examples use the `ApplyFixture` values: a source period of 100 units at 10.0000 with `netMonthly` 1000.00, co-termed 2026-01-01 to 2026-12-31 and anchored 2026-01-01. The effective date is 2026-06-15. The Add example is 15 units at a document-line unit price of 10.0000.

### Option (a): keep S4's no-repricing scope and accept the stale or null value

**Rule:** No change. `netMonthly` is copied from the source, or is null on Add.

| Case | Opened period |
|---|---|
| Update 100→80 | qty 80, unit 10.0000, `netMonthly` **1000.00** (consistent value would be 800.00) |
| Upgrade 100→120 | qty 120, `netMonthly` **1000.00** (understated by 200.00) |
| Swap 100→5 | qty 5, `netMonthly` **1000.00** |
| Add 15 | qty 15, unit 10.0000, `netMonthly` **null** |

- **Rounding rule:** None. No arithmetic is done.
- **Partial-period rule:** None. The value is copied whatever the effective date.
- **Effect on `AcceptedQuoteSubscriptionService`:** A stale value passes `:203-204`. A null Add period fails `:203-204` for any later typed change or renewal whose sources include it, whether named or picked by date (`:196-198`).
- **Effect on `AcceptedRampValidator`:** None directly. The stored row breaks the `netMonthly = money(unit × qty)` invariant that the validator enforces on quote-written rows (`:119-120`, `:204`).
- **Other effects:** Subscription MRR after 2026-06-15 is 1000.00 instead of 800.00 (`SubscriptionRateApplyService.java:62-63`). An Add is left out of MRR. `RAMP_APPLIED_V1` carries the stale or null value (`:55-58`).
- **S4 scope (#685):** Consistent with it. No code change.
- **Cost:** DRG-941 becomes a "documented as intended" close-out plus tests that pin the behaviour. The MRR error stays until a later story.

### Option (b): recompute `netMonthly = money(netUnitPrice × quantity)` (proposed default)

**Rule:** Set `netMonthly` from the unit price that `open()` already chooses (`:132`) and the line quantity (`:145`). Round with scale 2, HALF_UP, the same as `AcceptedRampValidator.money` (`:302`). The unit price is not changed. Nothing is fetched from pricing.

| Case | Calculation | Opened `netMonthly` |
|---|---|---|
| Update 100→80 | 10.0000 × 80 = 800.00000000 | **800.00** |
| Upgrade 100→120 | 10.0000 × 120 | **1200.00** |
| Swap 100→5 | 10.0000 × 5 | **50.00** |
| Add 15 | 10.0000 (line unit price) × 15 | **150.00** |
| Rounding, HALF_UP matters | 0.3350 × 3 = 1.0050 | **1.01** (HALF_EVEN would give 1.00) |
| Rounding, ordinary | 12.3456 × 7 = 86.4192 | **86.42** |
| Zero quantity | 10.0000 × 0 | **0.00** (allowed by `CHECK >= 0`) |

- **Rounding rule:** scale 4 × scale 4 gives scale 8. Round once to scale 2 HALF_UP before writing. Never round the unit price.
- **Partial-period rule:** `netMonthly` is the full monthly rate. It is not prorated when `effectiveFrom` falls inside a billing month. For example, an Update effective 2026-06-15 with anchor 2026-01-01 gives 800.00, not 800.00 × 16/30. `periodAmount` stays null as today (`:134-149`). No proration math is added. Partial-interval amounts stay with the quote path (`AcceptedRampValidator.java:182-218`).
- **Effect on `AcceptedQuoteSubscriptionService`:** A document-applied period always has a non-null `netMonthly` when it has a unit price. It passes `:203-204`, so a later typed change or renewal covering an Add date is no longer blocked by the null check.
- **Effect on `AcceptedRampValidator`:** None directly. Stored rows then satisfy the same invariant it enforces on quote data (`:119-120`, `:204`).
- **Other effects:** MRR after 2026-06-15 is 800.00 (Update) or 950.00 (Update plus Add), and `RampScheduleService` agrees. `QuoteContinuationPolicy:39` still refuses `DOCUMENT_APPLY` lines (§2).
- **S4 scope (#685):** This is a **narrow amendment** to #685, not something already inside it. It keeps "no repricing": the unit price is still copied and pricing is not called. It does break "copies the monthly amount" and "no rounding math is added", because it adds one HALF_UP rounding. It needs the owner's words. If accepted, DRG-941 also updates the three scope comments (`DocumentApplyPeriods.java:17`, `ApplyLine.java:9`, `DocumentApplyUpdateTest.java:15`) and changes `DocumentApplyUpdateTest.java:36` from 1000.00 to 800.00.
- **Cost:** About one line in `open()` plus tests. No migration and no new column.

### Option (c): carry an explicit amount from the document line

**Rule:** Set `netMonthly` from the change line's `net_amount`.

- `net_amount` exists as `numeric(19,4)` (`contract-asset-management/src/main/resources/db/migration/V1_7__contract_documents.sql:240`).
- It is set from the S3 pricing command (`CAM/documents/AmendmentWorkflow.java:293`). On the quote side it is the pricing-service continuation `amount` (`QS/lifecycle/LifecycleChangeService.java:396`, `:415`), on a line marked `prorationMethod DAILY` (`:407`).
- It is not on `ApplyLine` (`CAM/documents/apply/ApplyLine.java:10-21`) and not in the apply SELECT (`CAM/documents/apply/JdbcDocumentApplyGateway.java:146-147`).

**Meaning of `net_amount`: UNKNOWN.** The entity schema says only "from pricing service only" (`docs/renewals-amendments/amendment-entity-field-schema.md:134`). The draft OpenAPI types it as `Money` with no definition (`docs/renewals-amendments/prereq/DRAFT-openapi-amendments.yaml:2195`). This pass found nothing that says whether it is a monthly rate, a term total, a prorated amount or a delta. So the examples below are conditional, not real values:

| If `net_amount` is… | Update 100→80 | Add 15 | Result |
|---|---|---|---|
| a monthly rate for the end quantity | 800.0000 → 800.00 | 150.0000 → 150.00 | Same as (b), but only when pricing used the same unit price that `open()` keeps from the source (`:132`) |
| a delta | −200.0000 | +150.0000 | Update is **refused** by `CHECK (net_monthly >= 0)` (`V1_6:27`) |
| a prorated term amount (DAILY) | for example, 800.00 × 6.5 months | for example, 150.00 × 6.5 months | A term amount in a monthly field, so MRR is wrong |

- **Rounding rule:** scale 4 to scale 2. If `open()` does not round explicitly, Postgres rounds when the value is assigned to `DECIMAL(19,2)`. An explicit `setScale(2, HALF_UP)` would be needed so the rule is the same as everywhere else.
- **Partial-period rule:** Whatever pricing did, which is unknown. If the amount is DAILY-prorated, it is not a monthly rate.
- **Effect on `AcceptedQuoteSubscriptionService`:** Non-null when pricing set it, so `:203-204` passes. An unpriced line has a null `net_amount`, which the V1_7 constraints allow (`V1_7__contract_documents.sql:288-289`).
- **Effect on `AcceptedRampValidator`:** None directly. The stored row matches the invariant only if `net_amount == money(unit × qty)`, and nothing checks that.
- **S4 scope (#685):** It copies rather than computes, so it is closer to the wording "copies the monthly amount". But it widens what S4 reads (a new `ApplyLine` field and SELECT column), and it depends on a meaning nobody has defined. If the unit price and the amount come from different sources (`:132`), the row can be inconsistent.
- **Cost:** An `ApplyLine` and gateway change. Defining `net_amount` first, which is OQ-941-8. A validation rule for when the amount disagrees with unit × qty.

## 5. Proposed default

**Option (b), Proposed. Not accepted.**

Rationale:

1. **Invariant consistency.** Every quote-written period already satisfies `netMonthly = money(netUnitPrice × quantity)`. The validator checks it on accept (`AcceptedRampValidator.java:119-120`, `:204`), and the quote path checks it on read (`QuoteContinuationPolicy.java:44-49`). Under (b), document-applied periods are the only rows that cannot break this invariant.
2. **Correct MRR.** MRR is recomputed from `netMonthly` (`SubscriptionRateApplyService.java:62-63`, `RampScheduleService.java:80`, `:84`). Option (a) overstates or understates it, and (c) depends on an undefined field.
3. **Smallest change to the S4 scope.** The unit price is still copied, pricing is not called, and no proration is added. The only new step is one HALF_UP rounding that already exists in CAM.
4. **Removes the null that blocks later changes.** The null Add value currently blocks later typed changes through `AcceptedQuoteSubscriptionService:203-204`. Option (b) removes it for every Add whose line has a unit price.

What (b) does **not** do:

- It does not make the quote-continuation path accept document-applied lines (`QuoteContinuationPolicy:39`, OQ-941-3).
- It does not fix ARR (OQ-941-2).
- It does not change which unit price Swap and Upgrade use (OQ-941-4).
- It does not lift `ASSET_LIFECYCLE_HOLD`.

## 6. Tests DRG-941 must add for P01

These tests are written for the proposed default (b). If the owner picks (a) instead, the same tests pin the stale or null values listed under (a), and T15 and T16 expect a refusal. "Extend" means changing an existing test class. "New" means a new test method.

**Actions**

| ID | Test | Expected under (b) | Where |
|---|---|---|---|
| T1 | Update 100→80 at 10.0000 | Opened `netMonthly` 800.00. The closed period keeps 1000.00. | Extend `DocumentApplyUpdateTest` (change `:36` from 1000.00) |
| T2 | Add 15 at line unit price 10.0000 | 150.00 | Extend `DocumentApplyAddRemoveTest` |
| T3 | Upgrade 100→120 | 1200.00. Product id from the line, unit price from the source (`:132`). | New |
| T4 | Swap 100→5 | 50.00 (same quantity as the existing Swap fixture at `DocumentApplyAssetReplayTest.java:122`) | New |
| T5 | Remove and Terminate | No period opened. The closed period's `netMonthly` is unchanged. | Extend `DocumentApplyAddRemoveTest` |

**Date boundaries**

| ID | Test | Expected under (b) | Where |
|---|---|---|---|
| T6 | Effective date equals the source start (underflow retired) | Opened 800.00, source retired | Extend `DocumentApplyUpdateTest.effectiveDateAtPeriodStartRetiresTheUnderflow` (`:43-51`) |
| T7 | Effective date equals the contract end (single day) | 800.00, not prorated | Extend `DocumentApplyUpdateTest.effectiveDateOnContractEndIsASingleDay` (`:54-63`) |
| T8 | Effective date inside a billing month (2026-06-15, anchor 2026-01-01) | 800.00. `periodAmount` null. | New |
| T9 | Open-ended source (null effective end) | Computed the same way | Extend `DocumentApplyOpenEndedPeriodTest` |

**Rounding**

| ID | Test | Expected under (b) | Where |
|---|---|---|---|
| T10 | 3 × 0.3350 | 1.01 (HALF_UP, not HALF_EVEN) | New |
| T11 | 7 × 12.3456 | 86.42 | New |
| T12 | Quantity 0 | 0.00 | New |

**Totals reconcile to 0 (MRR only; ARR is gated by OQ-941-2)**

| ID | Test | Expected under (b) | Where |
|---|---|---|---|
| T13 | One unit with Update 100→80 and Add 15, then `SubscriptionRateApplyService.applyLocked` on a date after the effective date | MRR after − MRR before − Σ money(unit × Δqty) = **0.00**. Here 950.00 − 1000.00 − (−200.00 + 150.00) = 0.00. | New |
| T14 | Same data through `RampScheduleService` | `activeMrr` and `exitMrr` both 950.00, so the residual against T13 is 0.00 | New |

**Quote-driven change (DRG-941 AC-2)**

| ID | Test | Expected under (b) | Where |
|---|---|---|---|
| T15 | Quote continuation that selects a document-applied line | **Refused** at `QuoteContinuationPolicy:39` ("no trusted unit rate"). The same under every option. | New (quote-service) |
| T16 | `AcceptedQuoteSubscriptionService.mutate` where date-picked sources (`:196-198`) include a document-applied Add | Passes the `:203-204` null check. Under (a) it would be rejected. | New (CAM) |

## 7. Open questions for the owner

Each question is Proposed and has no owner decision.

- **OQ-941-1.** Choose (a), (b) or (c). The proposed default is (b).
- **OQ-941-2.** Should document-applied periods also set `annualRunRate` (= money(`netMonthly` × 12), as at `AcceptedRampValidator.java:148`) and `currencyCode`? Today both are null (`DocumentApplyPeriods.java:134-149`), so subscription ARR leaves these periods out (`SubscriptionRateApplyService.java:64-65`). An ARR reconcile test cannot pass under any option until this is answered.
- **OQ-941-3.** `QuoteContinuationPolicy:39` refuses `DOCUMENT_APPLY` lines. Keep the refusal, or admit them? This brief proposes neither. It only notes that DRG-941's AC-2 test must expect the refusal for now.
- **OQ-941-4.** Swap and Upgrade keep the **source** unit price (`DocumentApplyPeriods.java:132`), not the document line's `unit_price`, even though the product changes (`:138`). Under (b), the Swap's `netMonthly` is the old product's price × the new quantity. Is that intended? Changing it would be repricing, which is outside S4.
- **OQ-941-5.** An Add whose line `unit_price` is null gets a null unit price and, under (b), a null `netMonthly`. Should that line be blocked with a new block reason, or kept as null?
- **OQ-941-6.** `end_qty` is `numeric(19,4)` (`V1_7__contract_documents.sql:230`), but quote snapshots and `SubscriptionScheduleView` use `Integer` quantity (`QS/client/SubscriptionScheduleView.java:36`). Should fractional document quantities be refused?
- **OQ-941-7.** Existing data was not checked. A read-only count of `subscription_rate_periods` where `provenance = 'DOCUMENT_APPLY'` and `net_monthly` is null or differs from round(`net_unit_price` × `quantity`, 2) would settle this. No backfill is proposed.
- **OQ-941-8.** Only if (c) is chosen: what does `amendment_document_lines.net_amount` mean (monthly, term, prorated or delta)? Should apply refuse it when it disagrees with money(unit × qty)?

## 8. Not decided here

- Lifting `ASSET_LIFECYCLE_HOLD`, enabling S4, or changing any flag.
- Any repricing through pricing-service.
- Any proration or `periodAmount` on document-applied periods.
- Any backfill of existing rows.
