# DRG-959 clause library role table (proposal, owner decision pending)

Status: Proposed. The role mapping and the author/approver rule below are OWNER DECISIONS for drg to confirm. Nothing here is decided. Access control is by role alone: no account or owner scoping, no `account_id` claim, existing tenant scoping unchanged (drg ruling 2026-12-06, "roles only"). Cross-tenant and hidden resources stay 404; a missing or wrong role is 403 from the role gate.

Roles are existing ADR-016 app roles ([`infra/entra/opencrm-identity.json`](../../infra/entra/opencrm-identity.json)). No new role is introduced.

| Route | Allowed | Refused |
| --- | --- | --- |
| `POST /api/v1/documents/clauses` (add) | `DealDesk`, `SalesVP`, `CFO`, `Admin` | `CPQ.User`, no role, unknown role, `Internal.Invoke` service token: 403 |
| `POST /api/v1/documents/clauses/{clauseId}/versions` (revise) | same | same |
| `POST /api/v1/documents/clauses/versions/{id}/approve` | `SalesVP`, `CFO`, `Admin` | `DealDesk`, `CPQ.User`, no role, unknown role, service token: 403 |
| `POST /api/v1/documents/clauses/versions/{id}/retire` | `SalesVP`, `CFO`, `Admin` | same as approve |
| `GET` list and get, `POST /select` preview | any authenticated caller (unchanged) | anonymous: 401 |

Unauthenticated callers get 401 in `jwt` mode. In `dev` mode the chain permits everything, as for every other API.

## Author and approver separation (separate commit, easy to drop)

Approve refuses (403) when the approving actor equals the revision's `created_by`. The check is one private method, `ClauseLibraryService.requireSecondPerson`, and one call; removing both drops the rule. Revisions with no recorded author are not refused.

Open owner questions:

1. Are the author and approver role sets above right? (`DealDesk` author-only is a proposal.)
2. Must the approver differ from the author? Revisions already approved by their author are not changed by this code; any data action is a G04 decision.
3. Should `Admin` be exempt from the separation rule?

## Tests

- `ClauseSecurityTest` (real security chain, signed tokens): 401, 403 for role-less, `CPQ.User`, unknown role and service token, 200 per allowed role, reads stay open.
- `ClauseLibraryServiceTest`: `authorCannotApproveOwnRevision`, `selfApprovalRefusedAndSelectionUnchanged`, `aDifferentActorMayApprove`, `crossTenantApproveAndRetireAreNotFoundAndChangeNothing`.
