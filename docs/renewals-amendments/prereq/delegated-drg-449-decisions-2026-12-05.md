# DRG-449 (BC-05-03) delegated decisions, 2026-12-05

Story: [DRG-449](https://linear.app/drgamtd-workspace/issue/DRG-449) "[BC-05-03] Request pricing and display the
waterfall". Phase 1 Configure & Price, 5 points.

**Status: recommended, pending owner confirmation.** The owner has not pre-approved any fork below. Each one records
the option the implementing agent took, so the draft PR is reviewable. Any of them can be reversed before merge.

## Re-verification against main (2026-12-05)

The owner's code-evidence comment (2026-10-16) said: "Exists: `POST /quotes/{id}/calculate` calls pricing and stores
the waterfall; quote detail UI shows it. Remaining: QuotePriced event; real margin (fixed 40.0 placeholder, DRG-438);
re-price on line change (today it only re-sums)."

Checked against `main` at `156b1e4`:

- `QuoteService.calculate` calls pricing-service and stores list, discount, net and extended amount on each line, the
  totals, the financial metrics and the quote waterfall JSON. Unchanged.
- No `QuotePriced` contract or producer existed.
- DRG-438's margin wave (#1174 and earlier) is merged. In cost-basis mode (`opencrm.pricing.margin.source`, default
  `placeholder`) pricing-service puts each line's `LineMargin` in that line's result metadata under `margin`, with
  `marginFraction` when there is one. quote-service ignored it, and the quote detail line table showed only list price
  and net.
- Line add, update, remove and bulk remove only re-summed stored figures (`recalculateQuoteTotals`). Nothing re-priced.

## What was built

- `QuotePriced` v1 on `cpq.quote.priced`, owned by quote-service, PUBLISHED with its single producer
  `QuoteService.publishPriced`, called by `calculate` (both the full path and the partial-only continuation path).
- `quote_line_items.margin_fraction` (Flyway `V1_24`), filled by calculate from the line's `margin.marginFraction`,
  exposed as `marginFraction` on the line DTO and the frontend model.
- Quote detail line table: List price, Discount, Net, Margin columns.
- Quote detail: a line add, edit, remove or bulk remove on a flat DRAFT or REJECTED quote re-prices it through
  `calculate`.

## Forks

| # | Fork | Option taken | Why | Alternatives |
|---|---|---|---|---|
| D1 | Event contract | **One new contract**: `QuotePriced` v1, topic `cpq.quote.priced`, owner quote-service, **PUBLISHED** with its first producer. The registry edit is its own commit. | AC1. Follows DRG-451 (`QuoteExpired`) and DRG-448 (`QuoteLineAdded`). | RESERVED now and PUBLISHED later. Or reuse the RESERVED `PriceCalculated` (pricing-service owned), which is a pricing-run fact, not the quote's RequestPricing. |
| D2 | When it is emitted | **Every successful calculate**, in its transaction, after the priced lines and totals are flushed. A failed calculate rolls back and writes nothing. | A calculate is the RequestPricing command; each one is a new pricing of the quote. | Emit only when a figure changed, which needs a comparison and hides a deliberate re-price. |
| D3 | Event id | **Random per calculate**, also the outbox envelope id. | Two calculates are two pricings, so they must not dedupe. | Name-based on quote id and version, which dedupes a replay of the same version. |
| D4 | Payload v1 | `eventType`, `eventVersion`, `occurredAt`, `quoteId`, `quoteUuid`, `quoteNumber`, `tenantId?` (stored), `quoteVersion`, `currency`, `subtotal`, `totalDiscount`, `totalAmount`, `approvalState?`, `approvalTier?`, and `lines[]` of `lineItemId`, `lineItemUuid`, `lineNumber`, `productExternalId`, `quantity`, `listPrice`, `discountAmount`, `netPrice`, `extendedAmount`, `marginFraction?`. `NON_NULL`, unknown properties ignored. Aggregate `Quote`, keyed by quote id. | Gives consumers the priced quote without a lookup. | Omit lines, or add the waterfall JSON (large, already on the quote). Either is additive later. |
| D5 | Where line margin comes from | **pricing-service's existing per-line `margin` metadata** (DRG-438), read in quote-service. No pricing-service change. | Pricing already computes and returns it; a second derivation in quote-service would drift. | Add a typed `marginFraction` field to pricing's line result (wire change in pricing). |
| D6 | Margin under the placeholder source | **None: the line has no margin and the UI shows a dash.** The quote-level `estimatedMarginPct` 40.0 placeholder is not shown per line. | DRG-438 and `QuoteVersionFactsFactory` already treat 40.0 as not a margin. Showing it would present a fake figure. | Show the 40.0 placeholder per line. |
| D7 | Persisting margin | **New nullable column** `margin_fraction NUMERIC(12,6)` (V1_24), no backfill. Cleared when a later calculate returns none, and when an update resets the line to list price. A revision copy (clone) keeps it with the other priced figures it already copies. | Explicit and queryable, and it keeps the ramp snapshot JSON in `pricing_waterfall_json` untouched. | Put it in the line's `pricing_waterfall_json`, which the ramp snapshot and fingerprint code reads. |
| D8 | "Re-pricing on any line change is automatic" | **The quote detail UI re-prices** after a successful add, edit, remove or bulk remove, by calling `calculate`, when the quote is DRAFT or REJECTED and is not a ramp or continuation quote. If the re-price fails, the line change stays, the quote reloads and an error says to use Calculate. | Line edits keep working when pricing-service is down, and the line-item API and its callers (renewal drafts, imports, clone) do not change. Ramp quotes already have an explicit check-and-calculate step behind the stale banner. | **Server-side**: re-price inside the line command, which makes every line write depend on pricing-service and changes the line API's behaviour for every caller. Or after commit, best effort, which can fail silently. A server-side option is the follow-up if the owner wants API clients covered too. |
| D9 | Ramp and continuation quotes | **Not auto-repriced** (D8). | They need the seller to check periods against the term first, and the stale flag already blocks Submit, Send and Accept until Calculate. | Auto-reprice them too, which skips that check. |
| D10 | Migration number | `V1_24`. | Next free number on `main` at `156b1e4`. | If another branch merges a `V1_24` first, this file is renumbered before merge. |

## Not done here

- Server-side automatic re-pricing for API clients other than the quote detail UI (D8).
- A Testcontainers outbox IT for `QuotePriced` (the unit tests verify the single emission call and its payload; the
  existing outbox ITs cover the publisher itself).
- Showing the full pricing waterfall steps per line in the quote detail (the line table shows list, discount, net and
  margin, which is what the AC names).
