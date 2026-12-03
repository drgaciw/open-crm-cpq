# Delegated decisions: DRG-635 residual forks (OQ-635-*) and DRG-716 design — 2026-12-02

**Status:** Decided under explicit project-owner delegation on 2026-12-02. Adoption takes effect when this record merges to `main`. This record does **not** change Linear status. DRG-635 stays **In Review**.

## Authority

The owner, drg, wrote:

- 2026-12-02 9:31 PM CT: **"Use decision model to make these choices."**
- 2026-12-02 9:35 PM CT: **"Proceed with the implementation fan out subagents to execute."**

The model applied is the residual Decision brief [`story-drg-635-ramp-extend-term-decision-brief.md`](story-drg-635-ramp-extend-term-decision-brief.md) (#874). For each fork, its Recommended option is adopted unless a fact newer than the brief says otherwise. Already Adopted rows A1 to A10 are not reopened.

Precedent: OQ5 (2026-10-16) and [`delegated-renewals-amendments-decisions-2026-10-17.md`](delegated-renewals-amendments-decisions-2026-10-17.md).

**This is a delegated adoption, not the designated CPQ Decision score.** The scorer could not be invoked from the session that wrote this record. No PASS is claimed or inferred.

**Reading baseline:** `main` at `da96bb2ff7504c4eca636f4d256027f88dd12034`, which contains #750 and the #772 merge `aac05c1a`. Linear statuses read on 2026-12-02: DRG-635 In Review, DRG-716 Done, DRG-632 Done, DRG-339 In Progress.

## OQ-635 decisions

| ID | Fork | Decision |
|---|---|---|
| OQ-635-1 | PASS or Done after PRE-PASS 80 | **A.** Stay In Review until a PASS of 85 or more plus owner OK |
| OQ-635-2 | Preview versus atomic save | **A.** An unpaired request is a preview. A paired line plus expected version saves term and schedule atomically |
| OQ-635-3 | Inclusive end date | **A.** `start.plusMonths(duration).minusDays(1)` for growing dated terms |
| OQ-635-4 | Same-term catch-up and undated terms | **A.** Keep inherited and optional dates as landed |
| OQ-635-5 | Optimistic concurrency | **A.** Expected version required; the loser gets 409; no silent overwrite |
| OQ-635-6 | Client authoritative end date | **A.** Apply the response end date; an omitted field keeps the client value; an explicit null clears it. Real-browser proof is required (C-3) |
| OQ-635-7 | Coupling to #803, #871, #872 | **A.** Cite only. No percent regeneration and no short-tail reopen |
| OQ-635-8 | Ramp flag and GA | **A.** `opencrm.pricing.ramp.enabled` stays false. No GA from this story |
| OQ-635-9 | Further schema | **A.** No migration from DRG-635. The DRG-716 migration below is that ticket's own scope |
| OQ-635-10 | Further product work | **A.** NO-GO for DRG-635 until PASS. DRG-716 proceeds under its own ticket |
| OQ-635-11 | Scoring tuple freshness | **A.** Re-score the exact tested tuple with the current allowlist, including #772 (C-1) |
| OQ-635-12 | Siblings 633 and 634 | **A.** A separate Decision for each story |
| OQ-635-13 | DRG-339 apply path | **A.** Disclose that DRG-339 is In Progress. No GA or flag flip |
| OQ-635-14 | DRG-716 P04 audit | **A, refined.** It stays a separate ticket but **gates the DRG-635 PASS**. CPQ Decision ruled on 2026-11-01 that term extension is a P04 commercial decision, so the brief's condition "hard if audit required for PASS" applies |
| OQ-635-15 | Continuation-term extension | **A.** Out of scope. Standalone quotes only |

## Close-out choices

**C-1. Re-score tuple.**

| Field | Value |
|---|---|
| Head | `5ff98500fa8a316e49e86bc95e583e81f8bc607b` |
| Base | `cd9c23d93e6e9f1fe516db05ea4ead98590b7968` |
| Merge | `aac05c1ac85fca04c809c3e97ba07da1656512c7` |
| Full CI | 41383174321 |
| PR gate | 41383156877 |
| Earlier slice | #750 at `50085ff8` / 41348469854 |

Disclose two items to the scorer:
- #750 had no failing-first commit.
- #772 recorded local RED before each fix.

Run the score after C-2 and C-3.

**C-2. DRG-716 discrepancy.** Linear marks DRG-716 Done, but `main` at `da96bb2` has no audit write in `QuoteLineItemService.persistExtendedRamp` or `RampScheduleQueryService.extend` (verified by reading code), and the #772 delivery note calls DRG-716 unresolved. The audit is delivered under DRG-716 with the design below. Its Linear state should be reconciled by the owner.

**C-3. Browser UAT for #772.** This is required before the re-score. It runs against real quote-service and PostgreSQL:
1. Extend a dated quote from 36 to 38 months, then hard-reload.
2. Save the header and confirm the end date does not revert.
3. Extend again and confirm the end date is recomputed.
4. Make a stale-version save and confirm it gets 409 with no change saved.
5. Make a preview without saving and confirm nothing changes.

**C-4.** This record is the close-out. No further brief is needed.

**Housekeeping.** The "blocked by DRG-632" relation is satisfied, because DRG-632 has been Done since 2026-11-01.

## DRG-716 design (D-716-*)

These are settled under the same delegation and the 9:35 PM CT instruction to implement. They are an adjacent-grain choice consistent with OQ-612-1's Recommended reading. They do **not** adopt or close any open OQ-612-* or OQ-564-* row.

| ID | Decision |
|---|---|
| D-716-1 | **Store.** Reuse quote-service's append-only `commercial_decision_audit` (V1_11) as the quote-level grain, the same grain as the renewal draft-open writers. No new store, no `pricing_audit_log` change, no price body |
| D-716-2 | **Row fields.** `decision_kind = QUOTE_TERM_EXTENSION`, `operation = EXTEND_TERM`, `mode = RAMP_EXTEND`, `policy_id = quote-term-extension/v1`, `event_id` NULL, and `subscription_id` NULL for standalone quotes. Never a fabricated sentinel |
| D-716-2 | **Row content.** `inputs_json` holds the quote id, line id, expected version, previous duration, start date and previous end date. `outputs_json` holds the new duration, end date, post-save quote version and the schedule period count. JSON is deterministic |
| D-716-3 | **Migration.** One additive quote-service migration, `V1_22`, drops NOT NULL on `commercial_decision_audit.subscription_id`. The documented manual rollback refuses while NULL rows exist and never fabricates values. V1_17 stays an unused gap |
| D-716-4 | **Transaction.** The row is written in the same transaction as the paired save, after the version check. If the row is not written, the save fails and rolls back (fail closed). A 409 loser and an unpaired preview write nothing |
| D-716-5 | **`decided_by`.** The authenticated principal from the token (ADR-016), never a request field |
| D-716-6 | **Scope.** QuoteLineItemService, or a small writer next to it, plus the migration and tests. No API contract, flag, gateway, frontend or continuation-term change |

## What this record does not do

- It does not mark DRG-635 Done or claim a CPQ Decision PASS.
- It does not flip `opencrm.pricing.ramp.enabled`, the ACV version or any `opencrm.jev.*` flag.
- It does not adopt or close #803 OQ2–OQ7, #871 OQ-633-*, #872 OQ-634-*, #876 OQ-336-*, OQ-612-* or OQ-564-*.
- It does not authorize continuation-term extension.
- It does not claim CAM V1_16–V1_21.
- It does not deploy.

## Path to Done

1. Merge the DRG-716 audit with CI evidence.
2. Run the C-3 browser UAT on the live stack.
3. Get the designated CPQ Decision re-score of 85 or more on the C-1 tuple.
4. The owner gives OK, and DRG-635 moves to Done.
