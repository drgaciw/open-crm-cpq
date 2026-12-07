# DRG-463 (BC-07-06) obligation tracking: open decisions

Status: Proposed
Owner decision: _(blank, drg)_

## What the draft PR delivers

- RecordObligation, a per-contract list and FulfilObligation in contract-asset-management.
- `ObligationStatus` is `OPEN`, `FULFILLED` or `BREACHED` (enum and database check).
- `ObligationFulfilled` v1 on `cpq.contract.obligation.fulfilled`, written to the outbox with the transition.
- Every route needs the `Admin` app role (fail-closed default, D4). Tenant and actor from the verified token.
- No gateway route, no UI, no asset write path. The routes are not rate limited.

## API

| Command | Route | Result |
| --- | --- | --- |
| RecordObligation | `POST /api/v1/contracts/{contractId}/obligations` with `type` (`SLA` or `DELIVERABLE`), `title`, optional `description` and `dueDate` | 201, status `OPEN` |
| List | `GET /api/v1/contracts/{contractId}/obligations` | 200 |
| FulfilObligation | `POST /api/v1/obligations/{obligationId}:fulfil` | 200, status `FULFILLED`, event written |

## Who can call (as built)

| Caller | Record | List | Fulfil |
| --- | --- | --- | --- |
| Anonymous | 401 | 401 | 401 |
| Token without the `Admin` role (another role, a service token, no role) | 403 | 403 | 403 |
| `Admin` token without a GUID `tid` | 403 | 403 | 403 |
| `Admin` token of another tenant | 404 | 404 | 404 |
| `Admin` token of the contract's tenant | allowed | allowed | allowed |

CAM's other `/api/v1` write routes (subscriptions, amendments, signature envelopes) declare no role rule, so there
was no CAM role to reuse. The rule follows pricing-service's `ContractedPriceSecurityConfiguration`.

## Transitions (as built)

| From | Fulfil |
| --- | --- |
| `OPEN` | to `FULFILLED` |
| `FULFILLED` | refused, 409 |
| `BREACHED` | refused, 409 (see D2) |

## Not decided, so not built

Both acceptance criteria are covered without these. None of them is implemented.

| # | Question | Options | Behaviour in the PR |
| --- | --- | --- | --- |
| D1 | Who moves an obligation to `BREACHED`? | A. manual command; B. scheduled job when `dueDate` passes (with or without grace, per type); C. both | Nothing writes `BREACHED` |
| D2 | Can a breached obligation still be fulfilled (late fulfilment)? | A. no, breach is final; B. yes, keeping a separate breach record | Refused with 409 |
| D3 | Should breach emit an event? | A. `ObligationBreached` v1 with D1; B. no event | No event |
| D4 | Which app role may record, read and fulfil, and may service tokens do so? drg may relax the default. | A. a new obligation role; B. another existing role; C. any authenticated tenant user; D. keep `Admin` only | `Admin` only (fail-closed default); other roles and service tokens get 403; not reachable through the gateway |
| D5 | When to release through the gateway and build a screen? | After D4; CAM browser writes are currently held (AGENT.md) | Held |

## Limits

- `tid` is the interim per-deployment tenant value (ADR-016 / DRG-632), not account-level isolation.
- Obligations may be recorded on a contract in any status, including `EXPIRED` and `TERMINATED`.
- RecordObligation has no idempotency key: a retried POST records a second obligation.
