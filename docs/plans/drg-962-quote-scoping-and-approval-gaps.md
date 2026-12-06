# DRG-962: quote-service scoping and approval gaps

Status: Proposed
Owner decision: (blank, for drg)

## Ruling applied

drg's ruling for this issue is "roles only": role checks are the access control. No account or owner scoping
and no `account_id` claim are added; existing tenant scoping is unchanged. The account items in the issue
(create account check, account checks in compare, mark primary and matrix submit, the continuation account check) are
dropped under that ruling.

## What this change does (slice 1)

- Line add, update, group, single delete and mark primary take the same role set that already guards bulk
  remove (`LifecycleAuthority.ALLOWED`: CPQ.User, DealDesk, SalesVP, CFO). No new role.
- Policy evaluation, policy exception and tier suggestion load the quote through `QuoteVisibility`: a missing,
  another tenant's and an untenanted quote all read as not found.
- The legacy review approve route refuses a quote whose policy verdict is not PASS and points to the approval
  submission (409 `APPROVAL_REQUIRED`).

## Owner decisions

1. Role set for line writes and mark primary. Chosen here: `LifecycleAuthority.ALLOWED`. Alternative: reviewers only
   for mark primary. Background agent runs with a service token are refused on these writes.
2. Whether the legacy approve and reject routes should be retired (the gate above is the smaller step).
3. Whether the recorded 403 `TENANT_MISMATCH` on policy evaluation and exception should stay 404 as now.

## Deferred and follow-ups

- Ramp schedule expand and extend writes are flag-gated and off: `opencrm.pricing.ramp.enabled: false`
  (`backend/services/quote-service/src/main/resources/application.yml:121-122`). Fix before that flag is enabled.
- PUT/DELETE `/quotes/{id}`, calculate, clone and submit are deferred.
- Follow-ups: the existing `LINE_ITEM_QUOTE_MISMATCH` existence oracle, and the remaining unaudited
  `findByIdAndDeletedFalse` uses (`ApprovalService`, `QuoteService`).
- The legacy approve gate fails closed (503 when the evaluator is missing or unconfigured; evaluator errors propagate).

## Not done here

- Server-derived tier, verdict and breaches (seller-chosen tier on submit, client verdict on matrix submit). The
  derivation lives in approval-routing and is tied to DRG-960; it needs an approval-routing change.
- Flag-gated ramp routes and lifecycle changes (flags off).
