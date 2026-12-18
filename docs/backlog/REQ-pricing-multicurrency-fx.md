# Multi-currency pricing and FX rate management

**REQ-PRC-F3 · DRG-1028 · December 11, 2026 amendment · A6 / T16**

The pricing service prefers a published local price in the requested currency. A
quote currency mismatch still blocks ordinary line pricing with HTTP 422. A
separate internal preview can convert an amount only when a server-side policy
authorizes the specific rate and request. No approval policy ships by default.

## 1. Regional prices

For an effective published regional book, the batch resolver selects a matching
regional entry before consulting the global default. It queries the published,
effective default only for missing products and only in the same currency. Both
lookups require the default unit of measure (`EACH`) and an effective date range
covering the same day, including both endpoints. List and floor prices come from
the same entry. An unavailable match remains unmatched. The response's batch
`priceBookId` identifies the initially selected book.

The strict as-of resolver retains its exact-region requirement. The existing
[DRG-949 draft-book migration hold](../plans/drg-949-live-price-book-published-only-brief.md)
continues to govern legacy draft books.

## 2. Rate lookup and explicit authorization

| Operation | Required behavior |
| --- | --- |
| Record a manual rate | Existing administrator authorization applies. Accept positive rates with at most eight fractional digits and reject overlapping inclusive windows with HTTP 409 `CURRENCY_RATE_OVERLAP`. |
| `GET /api/v1/pricing/currency-rates` | Preserve HTTP 404 when the requested pair has no covering rate. |
| `POST /internal/v1/pricing/currency-rates/convert` | Require the [ADR-016](../adr/ADR-016-identity-authentication-service-trust.md) internal service identity and an explicit decision by the server's `CurrencyConversionPolicy`. Missing policy, denial or an undecided result returns HTTP 403 `FX_NOT_AUTHORIZED`. |

The internal request carries `fromCurrency`, `toCurrency`, `asOf` and `amount`.
The server selects the direct rate for the given day. The caller cannot provide
the effective rate or approval. With a policy installed, absence of a covering
rate blocks calculation with HTTP 422 `FX_RATE_NOT_FOUND` and classification
`ABSENT_COVERING_RATE`. An expired rate cannot stand in for a missing rate.

The policy receives the requested conversion and the immutable rate pin.
`rateAgeDays` measures elapsed calendar days from `effectiveDate` (the inclusive
rate start) through `asOf`, with zero on the start date. The policy decides
whether a covering rate counts as aged. It may allow that rate or reject it with
HTTP 422 `AGED_IN_WINDOW_RATE`. The service sets no age threshold.

Successful previews return the rounded amount, target currency, classification
(`IN_WINDOW_RATE` or `AGED_IN_WINDOW_RATE`) and pin. The pin records `rateId`,
`effectiveDate`, `direction` such as `USD->JPY`, `rateVersion`, exact `rate`,
`asOf` and `rateAgeDays`. Incomplete rate identity blocks conversion with
HTTP 422 `FX_RATE_UNPINNABLE`. The preview writes no quote or ledger entry.

## 3. Acceptance checks

| Check | Evidence |
| --- | --- |
| AC-FX-1 · precision | USD 19.99 × 151.25000000 equals 3023.4875 before rounding and JPY 3023 after rounding. |
| AC-FX-2 · ISO minor units | `CurrencyRounding` uses the currency's ISO scale and defaults to `HALF_UP`. KWD 12.3456 rounds to 12.346 and JPY 0.5 rounds to 1. Reject currencies without a usable minor unit. The [usage schedule](./REQ-usage-tier-rating.md) governs its own versioned rounding point. |
| AC-FX-3 · effective windows | A direct lookup retains HTTP 404. A missing rate during a required calculation yields HTTP 422. Conflicting windows yield HTTP 409. |
| AC-FX-4 · rate age | The same covering rate can be accepted or rejected as aged by different explicit policy decisions. |
| AC-FX-5 · evidence | Only server-selected rates can supply the pin. An internal identity alone grants no conversion approval. |
| AC-FX-6 · regional precedence | Effective published regional entries win over same-currency global entries. Other currencies and units cannot fill a gap. |

Verification lives in [CurrencyConversionTest](../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/currency/CurrencyConversionTest.java),
[CurrencyRateServiceTest](../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/currency/CurrencyRateServiceTest.java),
[CurrencyRoundingTest](../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/currency/CurrencyRoundingTest.java)
and [PriceBookInternalResolutionServiceTest](../../backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/internal/PriceBookInternalResolutionServiceTest.java).

## 4. Owner Decision 4

These decisions remain with drg under DEC-048 and DEC-053.

| Open decision | Status |
| --- | --- |
| FX-1 · native price books versus automatic conversion and its position in quote calculation | NEEDS_OWNER |
| Stale-rate day limit and when to warn, block or escalate | NEEDS_OWNER |
| Exception authority and override roles in the [approval matrix](../plans/drg-1025-pricing-approver-threshold-matrix.md) | NEEDS_OWNER |
| Inverse rates or triangulation | NEEDS_OWNER |
| Any change to the existing rate lookup's HTTP 404 contract | NEEDS_OWNER |
| Authoritative source of rates and any treasury or ERP feed integration | NEEDS_OWNER |

See also [shared pricing NFRs](./NFR-pricing-shared.md),
[contracted pricing](./REQ-pricing-contracted-policy.md) and
[ADR-006](../adr/ADR-006-entities-never-at-api-boundary.md).
