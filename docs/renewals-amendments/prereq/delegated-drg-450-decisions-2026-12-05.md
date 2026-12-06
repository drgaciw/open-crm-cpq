# DRG-450 (BC-05-04) delegated decisions, 2026-12-05

Story: [DRG-450](https://linear.app/drgamtd-workspace/issue/DRG-450) "[BC-05-04] Quote versioning and revision".
Phase 1 Configure & Price, 5 points.

**Status: recommended, pending owner confirmation.** The owner has not pre-approved any fork below. Each one records
the option the implementing agent took, so the draft PR is reviewable. Any of them can be reversed before merge.

## Re-verification against main (2026-12-05, `327afd47`)

quote-service had no quote version aggregate. `POST /quotes/{id}/clone` makes a separate quote with a new number and
no link back, `GET /quotes/compare` compares alternative quotes of one opportunity by product, and there was no
`QuoteRevised` contract. None of the three acceptance criteria was met.

## What was built

- `POST /api/v1/quotes/{id}/revise`, body `{expectedQuoteVersion, reason?}` (ReviseQuote).
- `GET /api/v1/quotes/{id}/versions` and `GET /api/v1/quotes/{id}/versions/{n}` (GetVersion).
- `GET /api/v1/quotes/{id}/versions/compare?from=&to=` (CompareVersions).
- `quote_versions` (Flyway `V1_27`), append-only.
- `QuoteRevised` v1 on `cpq.quote.revised`, written to the outbox in the revision's transaction.

## Forks

| # | Fork | Option taken | Why | Alternatives |
|---|---|---|---|---|
| D1 | What is a QuoteVersion? | **A frozen JSON snapshot** of the header and active lines (with ramp steps) in an append-only table. The quote keeps its id and number. | Prior versions are read-only by construction: no write path reaches them, and the database refuses UPDATE and DELETE. Existing quote commands need no "is this superseded" guard. | One quote row per revision, linked by lineage. Every mutator (lines, ramps, approval, send, accept, delete) would then need a guard. |
| D2 | Numbering | Frozen versions are 1, 2, and so on. **The live quote is the working version, highest frozen plus one.** Nothing is stored for it and no column is added to `quotes`. | A quote that was never revised is version 1 with no backfill. | A `current_version_number` column on `quotes`. |
| D3 | Which statuses can be revised | DRAFT, IN_REVIEW, APPROVED, SENT, REJECTED. **PENDING_APPROVAL is refused** (409 `APPROVAL_PENDING`); ACCEPTED, EXPIRED and CANCELLED are refused (409 `QUOTE_NOT_REVISABLE`). | A pending tiered approval is decided in approval-routing (ADR-013, ADR-016). ACCEPTED is committed; changes go through continuation or amendment. EXPIRED emits one event per quote (DRG-451), so reopening it would reuse that event id. | Allow EXPIRED, with a per-version `QuoteExpired` event id. Or let revise cancel a pending approval, which needs an approval-routing cancel command. |
| D4 | What revise does to the live quote | **Reopens it as DRAFT and withdraws the approval** (state NONE; tier and submission cleared). The frozen version keeps them. Prices and validity date are unchanged. | Update and line commands accept only DRAFT or REJECTED, so without reopening, an approved or sent quote could not actually be revised. It only ever withdraws an approval or a send on the quote. Approval-routing keeps its own records; nothing is cancelled there, so a ramp governance approval still matches while the priced ramp is unchanged. | Snapshot only, leaving status alone (a checkpoint, not a revision). Also reset validity or clear prices. |
| D5 | Who can revise | **Anyone who can see the quote** (`QuoteVisibility.requireVisible`): same tenant, and same account when the token carries `account_id`. No extra role. | Matches the other quote edit commands, which require no role. | Require a seller or Deal Desk role, or refuse account-scoped tokens. Worth an owner view, because revise withdraws an approval and a send. |
| D6 | Concurrency | Row lock and re-read, then **`expectedQuoteVersion` is required** (409 `QUOTE_VERSION_CONFLICT`). Revise always advances the quote's optimistic version. Unique `(quote_id, version_number)` is the safety net. | A retried or concurrent revise cannot freeze twice. Same shape as GroupLines (DRG-448 D12). | An idempotency key. |
| D7 | Line matching in CompareVersions | **By `lineNumber`** (stable, DRG-448); a row without one (written before `V1_23`) is matched by its line uuid. | A line number is never reused on a quote. | Match by product, as the opportunity comparison does; that is not line-level. |
| D8 | What CompareVersions reports | Added, removed and changed lines with before and after per field, the unchanged count, and changed header fields. Amounts compare by value. Raw pricing waterfall JSON is stored but not diffed. Either side may be the working version. | AC2 asks for a line-level diff; header changes cost little and explain the totals. | Lines only, or a waterfall step diff. |
| D9 | Event | **One new contract**: `QuoteRevised` v1, `cpq.quote.revised`, PUBLISHED with its single producer. Payload: quote identity, stored tenant, `revisedVersionNumber`, `currentVersionNumber`, `previousStatus`. The free-text reason is not published. Event id derived from quote uuid and frozen number. | AC3. | Include the snapshot or the reason. |
| D10 | Migration number | `V1_27`. This lane was first assigned `V1_25`; renumbered because DRG-453 ([#1252](https://github.com/drgaciw/open-crm-cpq/pull/1252)) adds `V1_26` and was set to merge first. | Flyway refuses a version lower than one already applied. | **Merge after #1252.** If this merged first, `V1_26` would become the out-of-order one. |

## Not done here

- Any UI for revising, listing or comparing versions.
- Documents, signatures and acceptance records are not tied to a version number.
- Existing status changes other than revise do not freeze a version; history starts at the first ReviseQuote.
- Calculate and clone are unchanged.
