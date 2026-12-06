# Pricing continuation evaluate (`POST /api/v1/pricing/continuation/evaluate`)

pricing-service route behind the lifecycle-change preview (DRG-974). It is read-only and prices nothing: every line comes back `UNBOUND`. The lifecycle-change flag stays off until the owner turns it on (G03); this note changes no flag.

## `409 POLICY_SELECTION_AMBIGUOUS` during a policy rollover

The route selects exactly one active rule set as of `policyAsOf`. If more than one is active and in effect for that date, it refuses with `409 POLICY_SELECTION_AMBIGUOUS` and prices nothing. Nothing in the code orders or times a rollover, so the 409 is deterministic: the same request keeps returning it until the rule-set data changes.

- The 409 is safe to retry: the call wrote nothing, so a retry cannot double anything.
- Retry after the rollover completes (the superseded version is expired or deactivated). The same request then succeeds with the new `policyId` and `policyVersion`.
- If the 409 persists after the rollover is done, two rule sets are active for the same date. Expire one; do not keep retrying.
- A caller that needs a stable answer can pin `policyId` and `policyVersion` in the request; a pinned request does not go through selection and is not ambiguous.

## `policyAsOf` default

When `policyAsOf` is absent the route uses today's date in UTC (DRG-983). Jev decided this with low confidence (0.60), so it is an owner-revisable default. Send `policyAsOf` explicitly when the date matters near midnight UTC.
