# DRG-949: live price book resolution and DRAFT books (decision brief)

**Status:** Proposed
**Owner decision (drg):** _blank_
**Date:** 2026-12-05
**Filed by:** a Claude Code session at drg's request. This is not an owner decision or approval.

## Problem

`PriceBookInternalResolutionService.findPriceBook`
(`backend/services/pricebook-service/src/main/java/com/opencrm/pricebook/internal/PriceBookInternalResolutionService.java:113-131`)
picks the regional book, or else the default book. It filters only on `deleted` and on the effective and
expiration dates. It never checks `PriceBookStatus`. So a DRAFT book that holds a region or the default
flag, and is within its dates, prices live quotes.

## OQ-2 answer: the DRG-431 backfill was partial

The status column comes from the pricing-service migration
`backend/services/pricing-service/src/main/resources/db/migration/V10__price_book_versioning_and_cost_books.sql`.
pricebook-service runs no migrations itself (`application.yml`: `flyway.enabled: false`, `ddl-auto: validate`).

* V10 adds `status VARCHAR(20) NOT NULL DEFAULT 'DRAFT'`.
* V10 then sets `status = 'PUBLISHED'` only `WHERE effective_date IS NOT NULL AND effective_date <= CURRENT_DATE`,
  as of the day the migration ran.

`effective_date` is nullable (V1 `price_books`; `PriceBookCreateRequest.effectiveDate` has no `@NotNull`).
`isEffective` (`:125-131`) treats a NULL effective date as live. So three groups of books are DRAFT today
but still resolve:

1. Pre-V10 books with a NULL `effective_date`.
2. Pre-V10 books that were future-dated when V10 ran and have become effective since.
3. Books created after V10 (entity default DRAFT, `PriceBook.java:45-49`) that were never published.

A PUBLISHED-only filter would stop resolving all three groups. Quotes in a region whose book is in one of
them would fall to the default book, or fail with `NO_PRICE_BOOK` if the default is in one of them. Whether
any such row exists in any environment is unknown: nothing was queried (that is G04 data access).

Also, every existing `PriceBookInternalResolutionServiceTest` fixture builds `PriceBook` without a status,
so it is DRAFT. That matches how real rows in groups 1-3 look.

**Conclusion:** the status filter is not shipped. It needs a data step first, which is a separate G04 story.

## OQ-1: proposed semantics (Proposed for drg, not decided)

Conservative, fail closed:

* A DRAFT regional book is skipped. Resolution falls through to the default book, as an out-of-date
  regional book does today.
* A DRAFT default book is not used. Resolution throws `NO_PRICE_BOOK` instead of pricing a live quote
  from an unfinished edit.

The two `@Disabled` tests in `PriceBookInternalResolutionServiceTest` encode exactly this:
`resolveBatchSkipsDraftRegionalBookAndFallsBackToPublishedDefault` (AC-1) and
`resolveBatchRejectsDraftDefaultBook` (AC-2). Both were run enabled against `main` and failed (red evidence
in the PR). If drg picks other semantics, change the tests before enabling them.

## OQ-3 fact

V1 creates `idx_price_book_region` as a non-unique index. Nothing stops two rows sharing a region. Once a
region can hold a DRAFT and a PUBLISHED book together (for example a new draft version of a published book),
`findByRegionAndDeletedFalse` returns `Optional` and fails at runtime before any status check runs.
Proposal: the eventual fix filters on status in the repository query (for example
`findByRegionAndStatusAndDeletedFalse(region, PUBLISHED)` and the same for the default), not in Java.
Whether a region may hold more than one PUBLISHED book is a further owner question.

## Proposed sequence

1. **G04 data story (separate, gated).** A read-only count per environment that drg runs:

   ```sql
   SELECT region, is_default, status, effective_date IS NULL AS no_effective_date, count(*)
     FROM pricing.price_books
    WHERE is_deleted = false
      AND (effective_date IS NULL OR effective_date <= CURRENT_DATE)
      AND (expiration_date IS NULL OR expiration_date >= CURRENT_DATE)
      AND (region IS NOT NULL OR is_default = true)
    GROUP BY 1, 2, 3, 4;
   ```

   Any DRAFT rows found there are books that price live quotes today. drg decides whether to publish them
   (backfill migration or `PublishPriceBookVersion`) or accept they will stop resolving.
2. **Code story (this issue, after 1).** Enable the two tests, add the status-filtered repository finders,
   switch `findPriceBook` to them, and keep the existing regional, default and expiry tests green by
   giving their fixtures `status(PUBLISHED)`. P01: the waterfall for a PUBLISHED book is unchanged, because
   only book selection changes.

## Not done here

No migration, backfill, data query, flag or production code change.
