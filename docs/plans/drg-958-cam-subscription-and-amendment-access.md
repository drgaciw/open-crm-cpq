# DRG-958 CAM subscription and amendment access: open decisions

Status: Proposed
Owner decision: _(blank, drg)_

Access model (drg ruling, 2026-12-06): roles only. Role gates plus the existing tenant (`tid`) scope. No account or
owner scoping and no `account_id` claim. Cross-tenant and hidden rows return 404; a token without `tid` returns 403
`TENANT_REQUIRED`.

## What the draft PR delivers

- Role gates (`CamRoleSecurityConfiguration`, path rules for every HTTP method, with a catch-all per route tree) on the subscription, ramp-schedule and amendment routes. Existing
  ADR-016 app roles only; the mapping below is a proposal.
- Tenant scope from the verified token on subscription list, by id, by customer, by status, activate, suspend,
  cancel, and the public ramp-schedule reads (by id and by number). The lookup for update is scoped too.
- Amendment tenant, caller and actor derive from the verified token. `X-Tenant-Id`, `X-Caller-Id` and `X-Actor-*`
  are no longer read.
- Amendment not-found messages name the requested id, not the stored tenant.
- `record-approval` needs a person (a service token is refused) and a well-formed `approvalRef`.

## Who can call (as built)

| Route group | Roles allowed |
| --- | --- |
| Subscription reads, ramp-schedule by number | `CPQ.User`, `DealDesk`, `SalesVP`, `CFO`, `Admin` |
| Ramp-schedule by id | the five above and `Internal.Invoke` |
| Activate, suspend, cancel | `DealDesk`, `SalesVP`, `CFO`, `Admin` |
| Amendment read, create, revise, submit, withdraw, send for signature | `CPQ.User`, `DealDesk`, `SalesVP`, `CFO`, `Admin` |
| Amendment record-approval, accept, execute | `DealDesk`, `SalesVP`, `CFO`, `Admin` |

| Caller | Result |
| --- | --- |
| Anonymous | 401 |
| Role outside the set (including `InstalledBase.Read`, `Internal.Invoke` on user routes, no role) | 403 |
| Allowed role, token without a GUID `tid` | 403 `TENANT_REQUIRED` |
| Allowed role, another tenant's row, or a row with no tenant | 404, same as a missing row |
| Allowed role, own tenant | allowed |
| No JWT at all (dev permit-all, schedulers, event consumers) | subscription calls not scoped; amendment calls 401 |

## Machine callers of the gated routes

| Caller | Route | Token | Effect |
| --- | --- | --- | --- |
| quote-service `QuoteContinuationService.readById` | `GET /api/v1/subscriptions/{id}/ramp-schedule` | service token, `Internal.Invoke` | Still works: the role set includes `Internal.Invoke` and an internal-service token is not tenant-scoped (a legacy row with no tenant stays readable). |
| quote-service `SubscriptionScheduleClient` | `GET /internal/v1/subscriptions/by-number/{n}/ramp-schedule` | service token | Unchanged (baseline `Internal.Invoke` rule, not scoped). |
| Gateway, SPA | subscription reads and transitions | relayed user token | Works for the allowed roles. A `CPQ.User` can no longer activate, suspend or cancel (D1). |
| ERP sync job, renewal scheduler, QuoteAccepted consumer | in-process service calls | none | Not affected: no JWT, no HTTP. |
| Amendment API | none found | none | No caller in the repository; no gateway route. |
| `scripts/verification/ramp-lifecycle-acceptance.mjs` | subscription reads, activate | synthetic user tokens | Updated: every synthetic token carries a fixed `tid`, and activation uses the `SalesVP` fixture (a `CPQ.User` can no longer activate). Not run here. |

`ai-service` does not call these routes (the match was a prompt string). Not verified: who holds `Internal.Invoke`
and the live role assignments, and whether the service token Entra issues to quote-service carries `tid`.

## Decisions for drg

| # | Decision | As built | Alternative |
| --- | --- | --- | --- |
| D1 | Which roles read, transition and amend | table above | A narrower set (for example `Admin` only, as obligations), or add the roles of record owners once they exist |
| D2 | Rows with no `tenant_id` (set when the QuoteAccepted tenant is absent or not a GUID) | Hidden from every tenant-scoped caller, visible when there is no JWT, and visible to an internal-service ramp read | Visible to all tenants, or backfill the tenant first (G04 data change) |
| D3 | The internal ramp read (G19), and the by-id ramp read for `Internal.Invoke` tokens | Internal by-number route left as is. The by-id route (`GET /api/v1/subscriptions/{id}/ramp-schedule`) admits `Internal.Invoke` and, for that role, reads across tenants, so quote-service's renewal read keeps working | Narrower: quote-service reads the `/internal/` by-number route instead, and the by-id route drops `Internal.Invoke` and the exemption. Not implemented; needs a quote-service change and your decision |
| D4 | `approvalRef` verification | Shape only (1 to 128 characters of letters, digits and `._:/-`), recorded with the token's actor | Verify the reference against an approval-routing record (a cross-service read, needs an approval id contract) |
| D5 | Amendment routes with no JWT | 401, because the workflow needs a tenant | Allow an unscoped mode in `dev` |
| D6 | Soft-deleted rows | List, by-customer, by-status and by-id still return them, as before | Filter them out (a behaviour change for readers) |

## Not in this change

- G15 account isolation of installed-base reads: needs the account model that the roles-only ruling excludes.
- The related note on `DocumentApplyOrchestrator` appending an audit event before a cross-tenant not-found.
- Contract or account ownership checks on amendments; gateway route for amendments (stays unrouted).

## Rollback

Revert the PR. No schema change, no migration.
