# DRG-705 — CPQ wizard step state and resume model — Decision brief

**Status:** Accepted
**Story:** DRG-705 ([UI-CPQ-01.1]). **Parent:** DRG-685. **Blocks:** DRG-706, DRG-707, DRG-708.
**Owner decision:** Accepted with edits by Claude Code session b3 under drg's delegation ("i delegate the DRG-705 decisions to you use jev to make the best choices", 2026-12-07). drg can override.
**Base:** `main` at `156b1e44`. No code changes in this brief.

> Filed by a Claude Code session at drg's request. Status changed to **Accepted** (with the edits below) under drg's
> delegation; see the owner decision above. drg can override.
>
> **Decisions (§4):** Q1: flat quote with no `totalAmount` after the last line change is `STALE_PRICE` (fails closed);
> general server flag is DRG-996. Q2: Blocked = terminal status or `approvalState = REJECTED`; rule-set and price-book
> blocks are a later follow-up. Q3: S2 uses quote lines only; no configuration-session client in the first cut.
> Q4: acceptance does not schedule DRG-705 or DRG-685. Linear DRG-705 comment 9f92d445.

---

## 1. Why this is a brief, not code

DRG-705 lists its own gate: "Accepted capability and state/interface matrix; scheduling of the parent epic."
The readiness plan says the same for W1
([cpq-next-wave-readiness-20261101.md](cpq-next-wave-readiness-20261101.md), "Proposed wizard children":
"Scheduled epic and an agreed capability/state matrix"). DRG-685 also says that creating the children
authorizes no implementation.

On 2026-12-05 neither gate is met:

- DRG-685 and DRG-705 are both in **Backlog**, unscheduled.
- No capability/state matrix exists in `docs/` (search for `wizard`, `UI-CPQ-01` and `DRG-705` under
  `docs/` finds only the readiness plan).

So this brief proposes the matrix for drg to accept, amend or reject. It does not schedule anything.

## 2. What `main` already gives a wizard (verified, `156b1e44`)

| Fact | Evidence |
| --- | --- |
| Quote lifecycle is a 9-value server enum: `DRAFT`, `IN_REVIEW`, `PENDING_APPROVAL`, `APPROVED`, `SENT`, `ACCEPTED`, `EXPIRED`, `CANCELLED`, `REJECTED`. | `frontend/libs/shared/models/src/lib/quote.model.ts:12-21` |
| Server identifiers for resume: quote `id` + `uuid`, line `id` + `uuid`, optional `dealExternalId`, optimistic `version`. | `quote.model.ts:318-324`, `:363` (quote); `:250-251`, `:280` (line) |
| Approval state is separate from status: `NONE`, `PENDING`, `APPROVED`, `REJECTED`. | `quote.model.ts:116`, field at `:355` |
| The only stale-price flag on the wire is `rampScheduleStale` ("Submit/send/accept require successful recalculation"). | `quote.model.ts:351-352`; server guard `backend/services/quote-service/src/main/java/com/opencrm/quote/ramp/RampScheduleGuard.java:90` |
| The server refuses a stale approval submission with HTTP 409 `STALE_APPROVAL_SUBMISSION`. | `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/ApprovalService.java:211` |
| Existing client actions: `create`, `update`, `calculate`, `submit`, `approve`, `reject`, `send`, `accept`, `expire`, `cancel`, line add/remove. | `frontend/libs/cpq/quotes/src/lib/quote.service.ts:164-262` |
| Quote routes are `/quotes`, `/quotes/new`, `/quotes/:id`. | `frontend/libs/cpq/quotes/src/lib/quotes.routes.ts:9-14` |
| No frontend client for configuration sessions exists yet. | No `configurationSession` / `configuration-session` match in `frontend/libs/**/*.ts` |
| State style: signals + HttpClient services; NgRx is held. | `AGENT.md` lines 4, 13, 174, 233 |

## 3. Proposed state/interface matrix (for acceptance)

### 3.1 Stages

The wizard derives its stage from the server's quote. It stores nothing authoritative itself.

| Stage | Entered when (derived) | May advance when |
| --- | --- | --- |
| S1 Context | No quote id in the route | A quote exists (created, or chosen by id) |
| S2 Configure | `status = DRAFT` and no lines | At least one line exists |
| S3 Price | `status = DRAFT`, lines exist | Not stale (see 3.2) and `totalAmount` present after `calculate` |
| S4 Review | `status ∈ {DRAFT, IN_REVIEW}`, priced, not stale | `submit` succeeds |
| S5 Approval | `status = PENDING_APPROVAL` or `approvalState = PENDING` | `status = APPROVED` (or no approval needed) |
| S6 Accept/handoff | `status ∈ {APPROVED, SENT}` | `accept` succeeds -> `ACCEPTED` |
| Terminal | `status ∈ {ACCEPTED, EXPIRED, CANCELLED, REJECTED}` | None; show links to the owning screens |

S7 (order/subscription/fulfillment kickoff) is **out of the model**. Subscription lifecycle actions and
asset writes are held (AGENT.md line 4). DRG-710 may show read-only links only.

### 3.2 Refusal rules

| Refusal | Condition | Reason code shown |
| --- | --- | --- |
| Stale price | `rampScheduleStale = true` | `STALE_PRICE` |
| Approval pending | `approvalState = PENDING` (any forward move past S5) | `APPROVAL_PENDING` |
| Approval rejected | `approvalState = REJECTED` or `status = REJECTED` | `APPROVAL_REJECTED` |
| Blocked lifecycle | Terminal status | `QUOTE_CLOSED` |
| Malformed context | Missing `id`/`uuid`/`status`, or unknown status value | `INVALID_CONTEXT` (wizard falls back to S1) |
| Version changed | Server `version` differs from the version the stage was derived from | `VERSION_CHANGED` (re-derive; never auto-advance) |

The server stays authoritative. A 409 from `submit`/`accept` maps to `STALE_PRICE` or `VERSION_CHANGED`
and re-derives the stage.

### 3.3 Resume

- The URL carries the quote id only (for example `/quotes/:id/wizard`; the route is DRG-706's call).
- On reload, the wizard reads `GET /api/v1/quotes/:id` and derives the stage again.
- Line identity is the server line `id`/`uuid`. The wizard never creates client-side line ids.
- No local or session storage is the source of truth. A stored "last stage" hint, if any, is ignored when
  it disagrees with the derived stage.

### 3.4 Interface (signals, no NgRx)

A pure function `deriveWizardState(quote: QuoteDto | null): WizardState` plus a small signal service that
holds the last-read `QuoteDto` and exposes `stage`, `canAdvance` and `refusal` as `computed` signals. Stage
adapters (DRG-707/708) depend only on this interface.

## 4. Open questions for drg

1. **Stale price for flat quotes.** `rampScheduleStale` covers ramp quotes only. Is "no `totalAmount`
   after the last line change" an acceptable flat-quote stale signal for the UI, or does the quote service
   need a general `priceStale` flag first (backend scope, outside DRG-705)?
2. **"Blocked" state.** The AC names a blocked state that has no server field. Is terminal status plus
   `approvalState = REJECTED` the intended meaning, or is something else (rule-set blocks, missing price
   book) meant?
3. **Configuration sessions.** Should S2 depend on a configuration-session client (none exists in the
   frontend), or on quote lines only for the first cut?
4. **Scheduling.** Accepting this matrix does not schedule DRG-685. Please say whether DRG-705 is
   scheduled when you accept.

## 5. What drg can do

- **Accept** section 3 (with edits). DRG-705 then becomes a frontend-only story: the pure derivation
  function, the signal service and Vitest for permitted and refused transitions, malformed context and
  version changes.
- **Amend** the open questions first.
- **Reject** and keep DRG-685 parked.
