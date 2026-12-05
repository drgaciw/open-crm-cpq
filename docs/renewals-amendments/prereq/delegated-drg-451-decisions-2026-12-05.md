# DRG-451 (BC-05-05) delegated decisions, 2026-12-05

Story: [DRG-451](https://linear.app/drgamtd-workspace/issue/DRG-451) "[BC-05-05] Validity, expiry and status machine".

**Status: recommended, pending owner confirmation.** The owner has not pre-approved any fork below. Each one records
the option the implementing agent took, so the draft PR is reviewable. Any of them can be reversed before merge.

## What was built

- `QuoteService.accept` refuses a SENT quote whose `validUntil` is before today (UTC): HTTP 409, error code
  `QUOTE_VALIDITY_EXPIRED`. Before this, a quote past its validity date could still be accepted.
- `QuoteExpiryJob`, a `@Scheduled` sweep behind `opencrm.quote.expiry.enabled`, moves eligible quotes to EXPIRED.
- `QuoteExpired` v1 on `cpq.quote.expired` is written to the outbox in the same transaction as the status change. It
  is written from one place, `QuoteService.markExpired`, which both the manual `POST /api/v1/quotes/{id}/expire` and
  the job use.

## Forks

| # | Fork | Option taken | Why | Alternatives |
|---|---|---|---|---|
| D1 | Which statuses can expire | **SENT only**, for both the manual endpoint and the job | The story's machine has Expired only after Sent. The existing manual `expire()` already allowed SENT only. Quotes before SENT cannot be accepted, so they cannot be accepted late. PENDING_APPROVAL quotes are decided in approval-routing (BC-04, ADR-016 decision 7), so the job never touches them. | Also expire DRAFT / IN_REVIEW / APPROVED past validity. This would need its own event semantics and would race BC-04 approvals. |
| D2 | Validity boundary and zone | `validUntil` is the **last valid day, inclusive**. "Today" is the **UTC** date. | `validUntil` is a `LocalDate` with no zone. UTC matches the repo's other due sweeps (`AssetLifecycleDueJob`). | Expire at the start of `validUntil`, or use the account's or tenant's zone. There is no zone on the quote today. |
| D3 | Quotes without `validUntil` | **Never expire** | These are rows from before DRG-447 set a 30-day default. Expiring them now would retroactively change customer-facing terms. | Backfill a date, or treat null as already expired. |
| D4 | Accept after expiry: status code | **409 CONFLICT**, `QUOTE_VALIDITY_EXPIRED` | The request is well formed, but the resource's state forbids it. This is the same family as `APPROVAL_PENDING` (409). The existing `INVALID_STATUS_TRANSITION` is 400. | 422 (no 422 precedent in quote-service), or 400 `INVALID_STATUS_TRANSITION`. |
| D5 | Does a refused accept also move the quote to EXPIRED? | **No.** It is a refusal only, and the transaction rolls back. | Keeps accept free of side effects on failure. The job, or a manual expire, makes the transition and emits the event. | Expire inline in a separate `REQUIRES_NEW` transaction, then refuse. |
| D6 | Manual expire of a SENT quote that is still within validity | **Allowed** (unchanged behaviour). The event records `trigger: MANUAL`. | Existing endpoint semantics, which some users may rely on to withdraw a quote. | Restrict manual expiry to quotes past validity. Withdrawal would then become a separate command. |
| D7 | Scheduler and multi-instance safety | Plain `@Scheduled`, **no ShedLock** | The repo has no ShedLock, and every existing job uses plain `@Scheduled`. Each quote is expired in its own transaction that re-checks the status. The `@Version` optimistic lock makes a concurrent second writer roll back, outbox row included. The event id is stable per quote, so a duplicate outbox row cannot be written. EXPIRED is terminal, so a repeated sweep is a no-op. | Add ShedLock: a new dependency and migration. |
| D8 | Flag default | `opencrm.quote.expiry.enabled=false` (env `QUOTE_EXPIRY_ENABLED`) | New quote-service flags default off (ramp, Jev). Turning it on changes customer-visible quote status, so it is the owner's call. | Default on. |
| D9 | Cadence | `poll-interval: PT15M`, `initial-delay: PT1M`, `batch-size: 100`, keyset paged by id | Validity is day-grained, so 15 minutes bounds the lag after UTC midnight without load. | Daily cron at 00:05 UTC. Simpler, but up to a day late after a missed run. |
| D10 | Tenant safety | The sweep reads across tenants, as a system process. Each quote is expired in its own transaction, and `tenantId` on the event is the quote's stored `tenant_id`, never the caller's. | No ambient tenant exists in a scheduled thread. Mixing tenants within one transaction is impossible by construction. | A per-tenant sweep loop. There is no tenant registry in quote-service to iterate. |
| D11 | Event contract | **One new contract**: `QuoteExpired` v1, topic `cpq.quote.expired`, owner quote-service, **PUBLISHED** with its first producer. The registry edit is in its **own commit**. | Follows #1190 (SubscriptionActivated). The AC says "emits QuoteExpired". | RESERVED now and PUBLISHED later. That needs no producer yet, but leaves the AC unmet. |
| D12 | Payload v1 fields | `eventId`, `eventType`, `eventVersion`, `occurredAt`, `quoteId`, `quoteUuid`, `quoteNumber`, `tenantId?`, `accountId`, `dealExternalId?`, `previousStatus`, `validUntil?`, `trigger` (`MANUAL` / `SCHEDULED`). `NON_NULL`, ignores unknown properties. | Mirrors `QuoteCreated`'s identity fields, so consumers can correlate. `trigger` lets CRM tell a withdrawal from a lapse. No totals: nothing was agreed. | Add the totals snapshot, or a `reason` enum. Either can be added later as additive fields. |
| D13 | Event id and aggregate key | `eventId` = name-based UUID of `"QuoteExpired:" + quote uuid`. This is also the outbox envelope id. The aggregate is `Quote`, keyed by `quoteNumber`. | One event per quote, deduped by consumers' inbox claims (ADR-018 D6). The `quoteNumber` key keeps the relay's per-aggregate ordering shared with `QuoteAccepted`. | A random id per emission. `QuoteCreated` keys by numeric id instead. |
| D14 | Clock | A package-private `setClock` test seam, defaulting to `Clock.systemUTC()`. It is not a constructor argument. | The 11-argument constructor is used by about 10 existing tests. A setter avoids touching them, and their assertions are unchanged. | A constructor parameter, which would edit every existing test's setup. |

## Open questions (not decided here)

- **OQ1: status naming gap.** The story's machine is Draft → **Priced** → Submitted → Approved → Sent →
  Accepted/Expired/Rejected. `QuoteStatus` has DRAFT, IN_REVIEW, PENDING_APPROVAL, APPROVED, SENT, ACCEPTED, EXPIRED,
  CANCELLED and REJECTED. There is no PRICED, and "Submitted" maps to IN_REVIEW or PENDING_APPROVAL. As instructed,
  nothing was renamed and no PRICED state was added. The owner should decide whether PRICED becomes a status, is
  derived from line pricing, or is dropped from the design.
- **OQ2:** Should APPROVED quotes past validity be refused at `send`? This change does not touch `send`.
- **OQ3:** Should CRM consume `QuoteExpired`, for example to move the opportunity? No consumer is added here.
- **OQ4:** Should the flag be turned on, and per environment?

## Rollback

- To drop the event: revert the registry commit **and** the emission in `QuoteService.markExpired`, because that code
  names `EventContractRegistry.QUOTE_EXPIRED_V1`. A PUBLISHED contract must have exactly one producer
  (`EventContractFitnessTest`).
- To stop expiry without a deploy: keep `opencrm.quote.expiry.enabled=false`. That is the default.
