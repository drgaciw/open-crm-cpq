# DRG-448 (BC-05-02) delegated decisions, 2026-12-05

Story: [DRG-448](https://linear.app/drgamtd-workspace/issue/DRG-448) "[BC-05-02] Add, remove and group quote lines
from configurations". Phase 1 Configure & Price, 5 points.

**Status: recommended, pending owner confirmation.** The owner has not pre-approved any fork below. Each one records
the option the implementing agent took, so the draft PR is reviewable. Any of them can be reversed before merge.

## Re-verification against main (2026-12-05)

The owner's code-evidence comment (2026-10-16) said: "Exists: line-item add, update, soft delete with sortOrder.
Remaining: configuration-hash reference on lines; grouping; stable line numbers; QuoteLineAdded event."

Checked against `main` at `ebdb2da`:

- configuration-engine now has FreezeConfiguration (DRG-428). It computes a lowercase-hex SHA-256 `ConfigurationHash`
  (`ConfigurationHasher`), stores it on `configuration_sessions.configuration_hash`, and publishes
  `ConfigurationFrozen`. DRG-425 (option selection) is merged.
- quote-service had no reference to it. `quote_line_items` had no hash, line number or group column, and there was
  no `QuoteLineAdded` contract. The owner's remaining list was still accurate.

## What was built

- AddLine (`POST /api/v1/quotes/{id}/line-items`) takes an optional `configurationHash` and assigns `lineNumber`.
  It writes `QuoteLineAdded` v1 to the outbox in the same transaction.
- RemoveLine is the existing soft delete (`DELETE .../{lineItemId}` and `POST .../bulk-remove`). It is unchanged, and
  line numbers are left in place.
- GroupLines is the new `POST /api/v1/quotes/{id}/line-items/group` endpoint, with body
  `{lineItemIds, groupName, expectedQuoteVersion}`.
- Revision copy (`POST /api/v1/quotes/{id}/clone`) copies `lineNumber`, `configurationHash` and `groupName`.
- Flyway `V1_23__quote_line_number_configuration_group.sql`, and optional fields on the frontend shared models.

## Forks

| # | Fork | Option taken | Why | Alternatives |
|---|---|---|---|---|
| D1 | Is `configurationHash` required on AddLine? | **Optional.** It is nullable on the line and in the request, and an unconfigured (legacy or simple) product line is still accepted. | Keeps every existing caller working: the UI, renewal drafts, continuation, clone and imports. quote-service cannot tell locally whether a product is configurable (see D3), so it cannot require the hash only for configurable products. | Require the hash for every line, which breaks existing callers. Or require it per product once product-service exposes "configurable". |
| D2 | Hash validation | **Format only**: `^[0-9a-f]{64}$`. This is checked by bean validation on the request (422 `VALIDATION_ERROR`), again in the service for non-HTTP callers (422 `INVALID_CONFIGURATION_HASH`), and by a DB CHECK constraint. | This is exactly the format `ConfigurationHasher` produces. | See D3. |
| D3 | Is the hash checked against a *frozen* configuration? | **No, this is a gap.** configuration-engine has no lookup by hash, and quote-service has no configuration-engine client and no projection of `ConfigurationFrozen`. | Adding a cross-service call or a new consumer and projection table is beyond a 5-point story, and it would make AddLine depend on configuration-engine being available. | **Follow-up (recommended):** quote-service consumes `cpq.configuration.frozen` into a local `frozen_configurations(hash, product_id, catalog_version, …)` projection. AddLine then refuses an unknown hash (422) and checks that the product matches. Or add `GET /internal/v1/configurations/by-hash/{hash}` to configuration-engine and call it synchronously. |
| D4 | Can an update change a line's hash? | **No.** An update may omit the hash (it is kept) or repeat it. Any other value, including attaching a hash to an unconfigured line, is refused with 409 `LINE_CONFIGURATION_IMMUTABLE`. The column is also `updatable = false` in JPA. | AC1: a line references exactly one configuration. Reconfiguring is RemoveLine and then AddLine, which gives a new line number and a new `QuoteLineAdded`, so the history stays auditable. | Allow the hash to be replaced on update. That needs a `QuoteLineReconfigured` event, which is not in the story. |
| D5 | How line numbers are assigned | **max(line_number) + 1 over all of the quote's lines, soft-deleted included**, read while AddLine already holds the quote row lock (`PESSIMISTIC_FORCE_INCREMENT`). A partial unique index on `(quote_id, line_number)` is the safety net. | This is the smallest model: no new column on `quotes` (a HIGH-centrality entity). Including removed lines means a number is never reused on a quote. | A `next_line_number` counter on `quotes`. Its extra value is D7 (non-reuse across a clone lineage). |
| D6 | Stability | **Never renumbered.** RemoveLine, bulk remove, reorder (`sortOrder`), update and GroupLines leave numbers alone. The column is `updatable = false`. Display order stays `sortOrder`, so the existing list order is unchanged. | AC2. | Renumber on reorder, which breaks references held by documents and approvals. |
| D7 | "Across revisions" | quote-service has no separate revision entity. A revision copy is `clone`, which **copies each line's number, hash and group unchanged**. Edits within one quote bump the `@Version` and never touch numbers. A new line added to a clone continues from the clone's own highest number, so it **can reuse** a number that was removed on the source *before* the copy. | Keeps D5 free of a counter. The copied lines keep their identity, which is what the AC asks for. | Copy a counter from the source (`quotes.next_line_number`), so numbers are never reused across a clone lineage. This is a small follow-up if the owner wants it. |
| D8 | Backfill of existing rows | Per quote, **active lines first in display order (`sort_order`, `id`), then removed lines**, numbered from 1. | Existing quotes show 1..n in their current order, and removed rows still reserve their numbers. | Number in `id` order regardless of deletion, which shows gaps on existing quotes. |
| D9 | Nullability of `line_number` | **Nullable in the DB.** The new binary always sets it. A NULL row can only come from a binary that predates V1_23 during a rolling deploy. | Keeps the migration safe for rolling deploys. The partial unique index ignores NULLs. | `NOT NULL`, which needs the old binary drained first. It can be tightened in a later migration. |
| D10 | Lines created outside AddLine | Renewal drafts number their lines `sortOrder + 1` (a new quote). A continuation quote's single line is `1`. Clone copies numbers (D7). None of these emit `QuoteLineAdded`. | They create a whole new quote in one command, which is not AddLine on an existing quote, and the fitness test allows exactly one emitter per contract. Their own quote-level events, if any, cover them. | Emit `QuoteLineAdded` from these paths too. That would need a shared emitter method and would change what consumers see for renewals and clones. |
| D11 | Grouping model | **A `group_name` label on the line** (max 100 characters, trimmed). A blank or absent name ungroups. There is no group entity and no nesting. | This is the smallest coherent model. Groups are presentation only. | A `quote_line_groups` table with ordering, subtotals and nested groups. Add it when documents need group subtotals. |
| D12 | GroupLines concurrency and scope | It mirrors bulk remove: the quote is looked up in the **caller's tenant**, locked `PESSIMISTIC_WRITE`, `expectedQuoteVersion` is required (409 `QUOTE_VERSION_CONFLICT` if stale), and the same editable statuses apply. It bumps the quote version (`updatedAt`) but does **not** invalidate pricing or ramp bindings, and it emits no event. | Grouping changes no commercial term. The ramp authoring fingerprint and the approval facts read explicit line fields, and `group_name` is not one of them. | Treat grouping as a commercial edit that invalidates pricing, or add a `QuoteLinesGrouped` event (not in the story). |
| D13 | Group on AddLine | **Not supported.** GroupLines is the only grouping command, and the PUT update leaves the group untouched. | This avoids PUT semantics where an absent field would ungroup a line. | Accept `groupName` on AddLine. |
| D14 | Event contract | **One new contract**: `QuoteLineAdded` v1, topic `cpq.quote.line.added`, owner quote-service, **PUBLISHED** with its single producer `QuoteLineItemService.addLineItem`. The registry edit is in its own commit and is a single appended constant plus its list entry. | AC3. This follows DRG-451 (`QuoteExpired`). | RESERVED now and PUBLISHED later. |
| D15 | Payload v1 | `eventType`, `eventVersion`, `occurredAt`, `quoteId`, `quoteUuid`, `quoteNumber`, `tenantId?` (the quote's stored tenant), `lineItemId`, `lineItemUuid`, `lineNumber`, `configurationHash?`, `productExternalId`, `quantity`. `NON_NULL`, and unknown properties are ignored. The aggregate is `Quote`, keyed by quote id, like `QuoteCreated`. | Gives consumers enough to correlate the line with its frozen configuration without another lookup. There are no prices, because a line is unpriced when it is added. | Add list price or the group. Either can be added later as an additive field. |
| D16 | Wiring the outbox into `QuoteLineItemService` | A **constructor parameter**. The six existing test constructions pass a mock. | Spring fails fast if it is missing, and there is no silent no-op default. | Setter injection with a no-op default (as DRG-451 did for its clock), which would hide misconfiguration. |
| D17 | Frontend | Optional `lineNumber`, `configurationHash` and `groupName` on `QuoteLineItemDto`, and `configurationHash` on `LineItemCreateRequest`, in `libs/shared/models`. There is no UI change. | Keeps the types consistent with the API. The UI for grouping and configured lines is a separate story. | Leave the frontend untouched. |

## Not done here

- Verifying the hash against a frozen configuration (D3).
- Non-reuse of line numbers across a clone lineage (D7).
- UI for GroupLines and for showing line numbers.
