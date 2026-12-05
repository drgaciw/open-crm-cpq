# DRG-439 [BC-03-10] Pricing simulation: AC refresh brief

**Status:** Proposed
**Owner:** _(blank: owner to assign)_
**Linear:** DRG-439 · wave DRG-944, slot 7
**Mode:** docs-only AC refresh (DoD v0.4 D-mode). It changes no code.
**Evidence base:** `origin/main` at `f26ed07954b900a4238d66380a5204cffb979119`. File and line references are against that commit.

> Filed by a Claude Code session at drg's request. This is not an owner decision or approval. The verdicts below are
> evidence for the owner. The refreshed ACs and slices are proposals.

## 1. Story and current ACs

**Story.** As a pricing admin, I want RunSimulation to apply a draft procedure or price book to historical quotes,
so that I can see the revenue impact before I release it.

**Current ACs (Notion import, never re-verified):**

1. Simulation runs against a sandbox version.
2. The `SimulationCompleted` event includes a delta summary.
3. No live quote is affected.

**Brief scope** (DRG-439 comment of 2026-12-05):

- AC-1: give each AC a verdict.
- AC-2: adopt the UAT case matrix.
- AC-3: flag P05–P07 if `SimulationCompleted` stays.

## 2. Method and limits

- GitNexus was run first and gave nothing usable. `query "pricing simulation"` returned no flows: the index is 78
  commits behind HEAD and FTS is not installed, so keyword search is degraded. `context` on the backend
  `PricingExecutionService` did resolve. Its callers are tests and the controller, and its outgoing reference is
  `RampPeriodPricer`. All verdicts below come from reading source. Refresh the index
  (`analyze --index-only`) before the code stories run `impact`.
- `git grep -n -i "SimulationCompleted\|RunSimulation"` over the whole tree returns **no matches** (exit 1).
- **The UAT plan is not on `main`.** `docs/plans/2026-11-29-gitnexus-plan-pricing-simulator-uat.md` exists only in
  local, unpushed commits:
  - `752571ab` ("docs(plans): add pricing simulator UAT plan")
  - `2493a1d0` on the local branch `drgamtd/drg-943-waterfall-line-attribution`
  It is **not** on `origin/drgamtd/drg-943-waterfall-line-attribution` (tip `18c60c25`) or on `origin/main`. This
  brief adopts its case IDs by reference (§6). The plan has to land on `main`, or be pushed somewhere durable, before
  a code story can cite it.

## 3. Per-AC verdicts

### AC 1. Simulation runs against a sandbox version: **Absent** (the prerequisite version models have landed)

What exists:

- **Read-only simulate endpoints.**
  - Controller: `PricingExecutionController.java:60-65` (`/simulate`) and `:70-77` (`/simulate/bulk`).
  - Service, both `@Transactional(readOnly = true)`: `PricingExecutionService.java:245-249` and `:262-300`.
  - These run the **live** configuration. Nothing in them can be pointed at a version.
- **Versioned drafts exist for all three candidate inputs:**
  - Procedures: `procedure/ProcedureStatus.java:3-6` (DRAFT / RELEASED). DRAFT versions are recorded at
    `PricingProcedureService.java:29-41` and released at `:51-67` (DRG-432, #1180).
  - Price books: `pricebook/PriceBookStatus.java:6-11` (DRAFT / PUBLISHED), with `versionNumber` at
    `PriceBook.java:45-54` (DRG-431).
  - Rule sets: `ruleset/RuleSetStatus.java:6-10` (DRAFT / ACTIVE / ARCHIVED).
- The simulator UI calls itself a "What-if sandbox": `simulator-page.component.ts:75`.

What is missing:

- **Rules.** `executeInternal` always loads `RuleSetStatus.ACTIVE` rule sets effective on the pricing date
  (`PricingExecutionService.java:339-340`). A request cannot name a DRAFT rule set or a DRAFT procedure version.
- **Procedures.** Released procedures do not price anything yet. `procedure/WaterfallExecutor.java:13` reads: "Not
  yet called by `PricingExecutionService`: `/execute` keeps its existing calculation."
- **Price books.** The price book comes from `priceBookResolutionClient.resolveBatch(region, products)`
  (`PricingExecutionService.java:365`). On the pricebook side, `PriceBookInternalResolutionService.java:113-131`
  picks the regional or default book that is effective on `LocalDate.now()`. Nothing lets a caller pin a price book
  id or version.
  - *Observation, unverified:* that lookup has no `DRAFT`/`PUBLISHED` filter. Before the sandbox slice relies on
    status, verify whether a DRAFT regional book can already be resolved for live pricing. This is outside DRG-439
    scope.
- **The admin's "draft procedure or price book" has no entry point.** No API parameter, DTO field
  (`BulkPricingSimulationRequest.java:19-23` holds only `contexts`) or UI control accepts a candidate version.

### AC 2. `SimulationCompleted` event includes a delta summary: **Absent**

- **No event.** Nothing named `SimulationCompleted` exists: no contract, no class, no topic (zero grep hits). The
  pattern a follow-up would copy is `PRICING_PROCEDURE_RELEASED_V1`, registered at
  `libs/common/.../event/EventContractRegistry.java:341-344` and published through the outbox in the release
  transaction at `PricingProcedureService.java:59-64`.
- **No revenue delta.**
  - The bulk response (`BulkPricingSimulationResponse.java`) carries only `totalRequests`, `successfulRequests`,
    `failedRequests`, `totalExecutionTimeMs` and `results`.
  - The bulk UI summary shows exactly those counts and the time (`bulk-simulator.component.ts:249-254`).
  - Nothing is a baseline, a candidate or a delta: no revenue totals, no per-currency difference.
- **Nearest building block.** DRG-311 ReplayCalculation (`CalculationReplayService.java:25-35`, `:50`, exposed at
  `CalculationTraceController.java:24-28`) re-executes a recorded calculation from its stored trace and compares
  every price element with exact decimals. Its result already carries `priceBookVersion`, `procedureVersion` and
  `replayedProcedureVersion` (`trace/CalculationReplayResult.java:15-23`). This is a per-quote "recorded vs now"
  diff. It is not "recorded vs candidate", and it does not aggregate.

### AC 3. No live quote is affected: **Partly met**

- **Met for Bulk and `/simulate`.**
  - Both run in read-only transactions (`PricingExecutionService.java:245`, `:262`) with `persistAudit = false`
    (`:248`).
  - The audit row is written only when `persistAudit` is set (`:561-564`).
  - pricing-service has no quote-service client, so neither path writes a quote.
- **Not met for the Single simulator.**
  - `SimulatorPageComponent.onSimulate` calls `pricingExecution.execute(context)` (`simulator-page.component.ts:463`),
    which is `POST /api/v1/pricing/execute` (`PricingExecutionController.java:50-55`) →
    `PricingExecutionService.execute` (`:159-161`, `persistAudit = true`).
  - Every Single run therefore writes a `PricingAuditLog` row with a full calculation trace
    (`PricingExecutionService.java:703-742`). The row is keyed to the fixed `quoteExternalId` `Q-SIM-001`
    (`simulator-page.component.ts:508`, `pricing-simulator.mock.ts:69`).
  - The quote waterfall view reads the **latest** audit row for a quote id
    (`WaterfallExplainService.java:37`), and `/audit/{quoteExternalId}` lists those rows.
  - So a Single run changes what those reads return for that id. No real quote record is mutated. It does, however,
    write live audit and trace state from a screen labelled a sandbox. The UAT plan records the same behaviour
    ("execute requests an audit trail").
- **Not testable against the story.** "Historical quotes" are never loaded (§4), so there is no historical quote
  whose isolation could be asserted.

## 4. Gap to the story intent

| Story element | Landed | Gap |
|---|---|---|
| **RunSimulation** command | Ad hoc `simulate` and `simulateBulk` over caller-supplied `PricingContext`s | No run concept: no run id, no stored run, no status, no population selector. |
| **Draft procedure** as the candidate | DRAFT procedure versions exist (DRG-432) | They are not executable: `WaterfallExecutor` is not wired into pricing. They cannot be selected per request. |
| **Draft price book** as the candidate | DRAFT/PUBLISHED price book versions exist (DRG-431) | Resolution is by region and today's date. There is no version pin across the pricing → pricebook boundary (`/internal/v1/price-books/resolve-batch`, `RestPriceBookResolutionClient.java:40`). |
| **Historical quotes** as the population | Recorded calculation traces in `PricingAuditLog` (DRG-311) and a per-audit replay | There is no selection by date range, region or quote set. The Bulk input is pasted JSON. |
| **Revenue impact** | Per-context `PricingResult` | There is no baseline vs candidate comparison and no per-currency delta totals. Approval-state shifts are not counted. |
| `SimulationCompleted` | — | It is absent, and so are its contract, topic and consumer. |
| **Pricing admin** only | The route `pricing/simulator` exists (`apps/crm/src/app/app.routes.ts:85-90`) | No pricing-admin restriction was found on the route or the simulate endpoints. Not verified in depth: confirm in the code story. |

## 5. Proposed refreshed ACs

The IDs are new so the Notion import can be traced. **SIM-AC6 depends on an owner decision** (§8, Q1).

- **SIM-AC1 · Candidate version.**
  - A RunSimulation request names a candidate: a DRAFT procedure version (`procedureKey`, `versionNumber`), a DRAFT
    price book version (`priceBookId`, `versionNumber`), or both.
  - The simulation prices with the candidate in place of the live one. Everything else stays as recorded.
  - An unknown version is rejected with a domain error code. So is a version not in DRAFT status, unless the owner
    allows RELEASED or PUBLISHED versions as candidates.
- **SIM-AC2 · Historical population.**
  - The request selects historical calculations from recorded traces, bounded by an explicit maximum. The filters
    are some of: date range, region, currency and explicit quote ids.
  - Recorded calculations that cannot be replayed (header-only or overflow traces, `TRACE_NOT_REPLAYABLE`) are
    counted as skipped, with a reason. They are never silently dropped.
- **SIM-AC3 · Per-quote delta.**
  - For each evaluated quote the result returns the baseline (the recorded result) and the candidate result. It
    covers at least net total, ARR and approval state, and gives the delta with exact decimals at the recorded
    scale.
  - Each row correlates to its quote id. Duplicates are kept distinct.
- **SIM-AC4 · Delta summary.** The run returns:
  - counts: evaluated, skipped and failed;
  - baseline total, candidate total, absolute delta and % delta, **per currency** (no cross-currency sum);
  - the count of quotes whose approval state changed, by from→to state.
- **SIM-AC5 · No live effect.**
  - A run writes no `PricingAuditLog` row and no quote state.
  - It emits no event other than SimulationCompleted, if SIM-AC6 is kept.
  - The candidate versions stay DRAFT and unchanged.
  - Tests assert that audit and quote repository state is unchanged across a run.
  - The **Single simulator no longer calls `/execute`.** It calls `/simulate`, unless the owner decides that Single
    should keep auditing; that decision must then be recorded and the "sandbox" label changed.
- **SIM-AC6 · `SimulationCompleted` (conditional).** If the owner keeps the event:
  - It is published through the pricing-service outbox in the same transaction as the run record.
  - It is registered as a versioned contract in `EventContractRegistry` with a topic.
  - Its payload is: run id, candidate version ids, population filter, the SIM-AC4 summary, and completion time.
    There are no per-quote customer details in the payload.
  - If the owner drops it, the SIM-AC4 summary is returned only from the run API, and this AC is deleted.
- **SIM-AC7 · Authorization.** Only the pricing-admin authority can start RunSimulation. The exact role name is to be
  confirmed against the gateway and pricing-service security config. Other users get 403 and no run is created.
- **SIM-AC8 · UI.**
  - `/pricing/simulator` lets an admin pick the candidate version(s) and the population, start a run, and read the
    delta summary and per-quote rows.
  - The existing Single and Bulk tabs keep their current behaviour, except for the SIM-AC5 endpoint change.
- **SIM-AC9 · Verification.** The case matrix in §6 is executed, and every case is recorded as passed, failed or
  blocked, with evidence.

## 6. Verification plan (adopted case matrix)

The matrix is from `docs/plans/2026-11-29-gitnexus-plan-pricing-simulator-uat.md` §8 (location: §2 above). It is
adopted **as-is** as the regression baseline for the existing Single and Bulk paths:

| IDs | Covers | Adopted oracle |
|---|---|---|
| S01–S03 | Deal type × region × currency × quantity tiers × term | Independently computed fixture values. No snapshots from the same service. |
| S04–S06 | Override, quantity, term and id validation; unknown product or customer | An invalid form sends no POST. Exact rounding. Retry works. |
| S07–S08 | Active, expired or unmatched rule and price book; approval states; repeat stability | Correct source and approval. Stable monetary fields under a fixed effective time. |
| B01–B03 | Paste or upload parsing; batch sizes 2, 49, 50, 51 and 200 | One Bulk request. Warning at 51, not 50. Last virtual row and JSON export count and order are correct. |
| B04–B06 | All pass, all fail, mixed results, duplicate ids; Single vs Bulk parity | No dropped or misassociated rows. **No bulk audit writes.** |
| R01–R03 | 4xx, 503, timeout, overlap, tab switch; keyboard and narrow viewport | No stale totals. Clear loading, error and retry. The latest intent wins. |
| P01 | 2/50/51 contexts plus bounded concurrency on an isolated stack | No crash or truncation. Baselines are recorded, not SLAs. |

Proposed additions for the refreshed ACs. They are new IDs and are **not** in the source plan:

- **H01–H04 · Historical population.** Filters; maximum bound; non-replayable traces counted as skipped; empty
  population.
- **D01–D04 · Delta.**
  - Per-quote baseline vs candidate with exact decimals.
  - Multi-currency summary with no cross-currency sum.
  - Approval-state shift counts.
  - Candidate identical to live gives a zero delta.
- **I01–I03 · Isolation.**
  - No audit, quote or outbox side effects beyond SimulationCompleted.
  - The draft stays unchanged.
  - The Single tab no longer writes audit rows.
- **A01 · Authorization.** A non-admin gets 403.

## 7. DoD v0.4 triggers

DoD v0.4 is the owner-approved Notion page linked from `docs/plans/cpq-next-wave-readiness-20261101.md:96`. This
brief does not restate its item text. It only maps the triggers named in the DRG-439 brief scope to slices.

- **This brief (D-mode):** C01, C07–C12, C14, D01–D06.
- **Follow-up code stories:** C03, C04 and C10 on every slice; P01; C20 for UI slices; C21 for the bulk/population
  path.
- **`SimulationCompleted` is in the refreshed ACs (SIM-AC6, conditional). If the owner keeps it, P05, P06 and P07
  are MUSTs for the event slice (slice D).** What that slice is expected to show, in this repo's event pattern:
  - outbox publication in the same transaction as the run record. This is the established P05 reading: see
    `docs/renewals-amendments/prereq/story-drg-668-stx3-subscriptionactivated-blocker-note.md:42`;
  - a versioned contract registered in `EventContractRegistry` with its topic;
  - contract and serialization tests on the payload.
  Map these to P06 and P07 against the Notion text when the story is written.

## 8. Proposed follow-up slices (proposals only; no Linear issues filed)

| Slice | Scope | Depends on | DoD v0.4 triggers |
|---|---|---|---|
| **A · Single simulator off `/execute`** | Frontend only: `onSimulate` calls `simulate`, and the subtitle and UAT spec text are updated. Closes the SIM-AC5 Single gap. | Owner Q3 | C03, C04, C10, C20, P01 (S01–S08, R01–R03 rerun) |
| **B · Candidate-version seam** | pricing-service: per-run override of procedure version, rule set or both. pricebook-service: version-pinned `resolve-batch`. SIM-AC1. | DRG-432 procedure execution wired, or the owner scopes it to the price book only (Q2) | C03, C04, C10, C21 |
| **C · RunSimulation over historical traces** | A run record. Population selection from `PricingAuditLog` traces. Replay with the candidate instead of today's config, reusing the DRG-311 replay path. Per-quote delta and per-currency summary. SIM-AC2–AC5 and AC7. | B | C03, C04, C10, C21, P01 |
| **D · `SimulationCompleted` event** | Outbox publish, contract registration, topic and tests. SIM-AC6. | C, owner Q1 = keep | C03, C04, C10, **P05, P06, P07 (MUST)** |
| **E · Simulation UI** | Candidate and population pickers, run status, delta summary panel, per-quote rows. SIM-AC8. | C | C03, C04, C10, C20, P01 |
| **F · UAT matrix execution** | Land the UAT plan on `main`. Extend `frontend/e2e/uat/specs/simulator.mjs` with B01–B06 and the §6 additions. Run the matrix. SIM-AC9. | A for I03; C and E for H/D cases | P01, C20, C21 |

Slices A and F (S/B/R/P cases only) can start now. B, then C, are the critical path for the story's intent.

## 9. Open questions for the owner

1. **Keep `SimulationCompleted`?** Keeping it makes slice D and P05–P07 mandatory. Dropping it leaves the summary
   API-only. Is there a consumer, such as notification or an approval/release gate?
2. **Candidate scope.** Price book drafts, procedure drafts, or both? Procedure drafts need `WaterfallExecutor` wired
   into pricing (it is not today).
3. **Single simulator audit.** Should the Single tab stop writing audit rows (switch to `/simulate`), or is the audit
   intentional? Either way, record the decision.
4. **Run size and execution model.** Synchronous with a hard cap, or an asynchronous run record with status? This
   decides whether "completed" is a real lifecycle state.
5. **Baseline definition.** Is the baseline the recorded result (trace replay as recorded) or today's live
   configuration? This brief assumes the recorded result.
