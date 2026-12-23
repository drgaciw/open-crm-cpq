# Lifecycle correctness changes (December 2026)

Behaviour changes shipped with PR #1450, with their limits. This note lifts no hold.

## Changed behaviour

1. **SKU-replacement `DOWNGRADE` revoke date** (`POST /api/v1/contracts/fulfilment-decomposition/decompose`). The `REVOKE` request is scheduled with `notBefore` set to the request unit's `entitlementEndDate` when present, otherwise `effectiveDate`.
   *Boundary:* an end date earlier than the effective date is used as-is; whether that should be allowed is an open policy follow-up. The amendment document line has an `entitlement_end_date` column, but no current amendment-line code path populates it; decomposition reads the date from the request.
2. **Multi-line continuation audit** now records each line's rate periods (`outputs_json.lines[].periods` in `commercial_decision_audit`).
   *Boundary:* older rows keep only `periodCount`.
3. **Contracts UI.** The Start Amendment notice no longer cites the old acceptance and pricing gates. *Back to contract* on the amendment list returns to the originating subscription.
   *Boundary:* the screen stays amend-only and offers no renewal. Return navigation relies on the numeric `subscriptionId` query parameter; without a valid one it goes to `/contracts`.
4. **Co-term `ALIGN_TO_AGREEMENT`** refuses (422 `VALIDATION_ERROR`) duplicate entries for the anchor agreement that state different `currentEndDate` values.
   *Boundary:* identical duplicates still resolve. `co_term_mode` is still not written, and agreement merge remains excluded.
5. **`TRUE_UP_SNAPSHOT` preview** (`POST /api/v1/contracts/lifecycle-dry-run/preview`) refuses (400 `INVALID_DRY_RUN_REQUEST`) a `trueUp` that is absent, `null`, or has every field null or `""`.
   *Boundary:* partial blocks and explicit zeros are accepted (missing numbers count as zero). Whitespace-only strings are accepted and returned as null. The response does not yet carry the other adopted F9 fields: `excess` (only `overageQuantity`), `rateSource`, `maintenanceTrace`, `snapshotHash`, or a `trueUp.policyVersion` (`pins.policyVersion` only echoes the request).

## Replay over existing rows

A SKU-replacement `DOWNGRADE` decomposed before this change stored the `REVOKE` `notBefore` as the effective date. Re-running it with an `entitlementEndDate` that differs from that date returns **409 `DECOMPOSITION_CONFLICT`** and leaves the stored rows untouched. With no end date, or one equal to the effective date, the planned date is unchanged.

There is **no automated repair or backfill** of historical rows. Do not edit them by hand without an owner decision.

## Reproduce

Run from the repository root. Backend unit tests (no Docker):

```bash
(cd backend && ./mvnw -Punit-tests -pl services/contract-asset-management,services/quote-service -am test \
  -Dtest='FulfillmentDecompositionEngineTest,CoTermPolicyServiceTest,LifecycleDryRunServiceTest,QuoteContinuationDecisionAuditTest' \
  -Dsurefire.failIfNoSpecifiedTests=false)
```

Persistence and replay-conflict test (**needs Docker**; do not add `-Punit-tests`, which excludes it):

```bash
(cd backend && ./mvnw -pl services/contract-asset-management -am test \
  -Dtest=FulfillmentDecompositionIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false)
```

Frontend (no Docker). This runs the whole `cpq-contracts` project, including the `amendment-detail`, `amendment-list`, `start-amendment`, `asset-list` and `contract-detail` component specs:

```bash
(cd frontend && npm ci && npx nx test cpq-contracts)
```

## UAT limits

The DRG-537 journeys A1–A7 in `frontend/e2e/uat-drg-537-amendments.mjs` run against **mocked transport only** (`--mode=mock`, with a local Angular dev server). `--mode=live` is a readiness probe, not those journeys. The gateway currently has no route for the contract amendments, lifecycle-changes or other `/api/v1/contracts/**` paths, so the live amendments check cannot pass through it.
