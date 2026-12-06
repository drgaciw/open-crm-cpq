# DRG-959 AC-3: tenant on signature envelopes, backfill proposal

Status: Proposed
Owner decision: (blank, drg)

## Landed in this change (no data touched)

- `signature_envelopes.tenant_id` (nullable UUID, indexed), migration `V1_27`. Rollback script under `db/rollback`.
- New envelopes get the tenant of the caller's token (`tid`). A call with no token (dev permit-all) stores no tenant.
- Get and void are scoped to the caller's tenant. An envelope of another tenant, and an envelope with no tenant, answer 404 like a missing one.
- Send, get and void have role rules (proposal, see the PR). Access is by role and tenant only.
- The provider webhook is unchanged: it is an `Internal.Invoke` service route and loads the envelope by id without a user tenant.

## Needs an owner decision (G04, data)

Envelopes created before `V1_27` have no tenant, so tenant-scoped callers cannot read or void them. Options:

- **A. No backfill.** Old envelopes stay unreachable through the API for scoped callers; they still complete through the webhook. Choose this if no old envelope matters.
- **B. Backfill from the aggregate.** Set `tenant_id` from the owning document row (`aggregate_type`, `aggregate_id`) where that row has a tenant. Rows with no resolvable owner stay null. Needs a dry-run count first and a reviewed one-off script run by the owner.
- **C. Backfill with the deployment tenant.** The tenant is a per-deployment value (single issuer per deployment), so one `UPDATE ... SET tenant_id = <deployment tid> WHERE tenant_id IS NULL`. Simple, but wrong if a deployment ever hosts several tenants.

Proposed default: B with a dry run, falling back to A for unresolvable rows. No backfill has been run.
