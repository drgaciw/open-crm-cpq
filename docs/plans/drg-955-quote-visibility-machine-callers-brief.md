# DRG-955: quote visibility for machine callers and quotes without a tenant

Status: Proposed

## Context

Quote read, change and line-item routes use the shared visibility rule (`QuoteVisibility`):

- no token (dev permit-all, unit tests): not scoped;
- a token without `tid`: 403 `TENANT_REQUIRED`;
- another tenant, another account (`account_id`), or a quote with no `tenant_id`: 404 for a token caller.

No service exemption is part of this change.

## Paths to decide

| Path | Behaviour under the rule |
| --- | --- |
| Scheduled quote expiry | Runs without a token. Unchanged. |
| Line group and bulk-remove | Same rule. Without a token they are no longer limited to untenanted quotes. No in-repo machine caller found. |
| `ai-service` line-item read | Relays the user token. Without a user context it sends the service token, which then sees only quotes of its own `tid`. |
| `scripts/verification/ramp-lifecycle-acceptance.mjs` | Its synthetic tokens carry no `tid`, so quote routes answer 403 until the fixture adds one. |
| Renewal drafts opened from `SubscriptionRenewalEligible` | Created without a token, and the event carries no tenant. Token callers get 404. |
| Quotes created by a service caller | `tenant_id` is stored only from a user token. Token callers get 404. |
| Continuation drafts authored by users | Tenant stamping is tracked in DRG-956. Merge that first. |
| Rows from before `tenant_id` | Token callers get 404. Any backfill is a data change (G04). |

## Options for quotes without a tenant

- **A. Keep the rule as is.** No new exemption. These quotes stay unavailable to token callers.
- **B. Give system-created drafts a trusted tenant at creation.** Needs a source for it, such as an additive event field
  or the target subscription's stored tenant, in its own change.
- **C. Backfill existing rows.** Data change, G04.
- **D. Let named service identities or roles see untenanted quotes.** Widens access; depends on the tenant model
  (ADR-036, G07).

Proposed default: A now, then B for system-created drafts.

## Owner decision

Decision: _______

Decided by / date: _______
