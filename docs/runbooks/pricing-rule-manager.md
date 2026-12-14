# Pricing rule manager

Pilot only. Managed versions are tenant snapshots of line pricing policy. Nothing in this note turns the feature on. Leave `opencrm.pricing.line-rules.enabled` false. Leave `opencrm.pricing.managed.tenants` empty unless a named tenant is on the allowlist. Do not auto-convert or re-enable legacy DRL. Use isolated data.

The single Pricing Simulator default is a non-persisting preview. **Simulate** posts `/api/v1/pricing/simulate` and does not write an audit or a quote. **Audited execute** is a separate labeled button and posts `/api/v1/pricing/execute`. Do not send a draft policy id to either call.

The single form sends a real pricing line type (default `SAAS_SEAT_NAMED`), term as `durationInMonths`, and a price book region. Regions are `NA`, `EMEA`, `APAC`, `LATAM`, plus `DEMO-NA`, `DEMO-EMEA`, `DEMO-APAC`, `DEMO-LATAM`, and `DEMO-GLOBAL`.

Managed comparison is not on the simulator. The header link goes to `/rule-sets`. Comparison, publish, and rollback of a managed snapshot happen there.

## Isolated release drill

Run from the repository root with Docker, Java 25, installed frontend dependencies and Playwright Chromium. Build the CRM app with `nx build crm --configuration=production` from `frontend`. From `backend`, package `services/pricing-service,services/quote-service,services/pricebook-service` with the Maven wrapper and `-am`. Then run `node frontend/e2e/uat-managed-pricing.mjs` from the root. The script creates an internal Docker network and removes its containers and volumes afterward. Set `PILOT_EVIDENCE` to a new output directory for each run.

The Angular shell uses a test CSRF cookie and Playwright routes in place of the gateway. Pricing and quote verify signed test tokens against a temporary key. Pricebook runs in the dev profile on the private network. The drill seeds a pricing product replica, a published USD book, a customer and ten draft sets. It never needs credentials for a shared environment.

1. Check 11 sets, 10 empty drafts and 8 active pricing rules. Search for the 12% tier. Treat the [inventory](../plans/pricing-rule-library-inventory.md) team names as proposed stewards until confirmed.
2. Only in the disposable tenant, enable line pricing and allowlist the test tenant. The line-stage flag also activates legacy line rules. An empty managed allowlist alone does **not** isolate those legacy effects. Never use this setup on a shared server.
3. Publish a zero-discount baseline for EMEA. The seeded line rule otherwise already gives a 12% discount. Price 500 named seats for 12 months at $100 per seat and verify $50,000.
4. In Managed policies, use the named seat template with the same scope. Compare against the published version. Require $50,000 baseline, $44,000 candidate and a −$6,000 difference. Require every context to succeed and at least one eligible match. A newer comparison invalidates an earlier one. Submit within 30 minutes. Repeat after a changed baseline.
5. Use three distinct people. Deal Desk drafts, compares and submits. The CFO approves. Admin compares and publishes. Recheck the digest. An intervening overlapping release requires a fresh draft and review. Sales creates and calculates the quote with CPQ.User. The pricing service resolves the published book price. Only explicit manual overrides require a reviewer.
6. Inspect the recorded quote and waterfall. Require $88 per seat, $44,000 total, one $6,000 discount and the reviewed version. Prepare rollback from the zero-discount snapshot. Repeat comparison, submission, approval and publication. A new quote must return to $50,000 and the previous quote must remain $44,000.

Stop on any unexpected match, access denial, changed stored quote, price difference, missing attribution or audit write during preview. Suspend new releases and quote calculations. Preserve the history and evidence. If it is unsafe to price, disable the line stage and remove the pilot tenant, then verify the default baseline before resuming. An approved rollback while enabled is a new publication. A database migration rollback is not a policy rollback. Live activation requires a separate owner decision.

## Verification

- Vitest: `cpq-pricing-simulator` simulator-page specs. Default Simulate calls `simulate`. Audited execute calls `execute`. The posted context carries `SAAS_SEAT_NAMED`, `durationInMonths`, and `DEMO-NA` when that region is selected.
- Offline acceptance (no browser, no API): `node --test frontend/e2e/uat/specs/simulator-acceptance.test.mjs`
- Browser acceptance, only against an isolated static listener: `node frontend/e2e/uat-simulator-acceptance.mjs --mock --base http://127.0.0.1:<port>`. The script refuses `:4200`, `:8080`, and `:8081`. It answers `POST /api/v1/pricing/simulate` with a synthetic fixture and aborts every other write, including execute. It does not click Audited execute.

## Rollout

- [ ] Confirm `opencrm.pricing.line-rules.enabled` is false on the target.
- [ ] Confirm `opencrm.pricing.managed.tenants` is empty, or lists only the pilot tenant.
- [ ] Ship the simulator UI change without publishing a managed policy in the same change.
- [ ] On a non-production tenant, run Simulate once. The result renders, and `GET /api/v1/pricing/audit/{quoteExternalId}` does not gain a row.
- [ ] Confirm the primary button is Simulate and the secondary button reads Audited execute.
- [ ] Select `DEMO-NA`, term 12, line type SaaS Named Seat. The simulate body region is `DEMO-NA`, `durationInMonths` is 12, and `lineItemType` is `SAAS_SEAT_NAMED`.
- [ ] Open Compare on rule sets. The address is `/rule-sets`. The simulator does not call compare.
- [ ] Leave legacy DRL untouched.

## Reconciliation

- [ ] After a simulate-only session, the audit count for that quote is unchanged. The form seed quote is `Q-SIM-001`; treat it as synthetic.
- [ ] After one explicit Audited execute, exactly one new audit row exists, and its input snapshot matches the submitted line type, `durationInMonths`, and region.
- [ ] The price book region on the request matches the book that priced the result. `DEMO-NA` must resolve to the DEMO-NA book. A mismatch is a failed reconciliation. Do not retry it through execute.
- [ ] Managed revisions stay immutable. Read history. Do not edit a published snapshot.
- [ ] A rule-sets comparison reports delta as candidate minus baseline per currency, with no quote write and no audit write.

## Rollback

- [ ] Stop using Audited execute for pilot quotes.
- [ ] Restore the previous simulator UI if operators must not see the split actions. The HTTP routes stay. Rollback does not rewrite stored audits.
- [ ] Keep audit rows that an explicit execute already wrote. They are history.
- [ ] Roll back a managed policy by cloning the previous snapshot: `POST /api/v1/rule-sets/managed` with that definition, compare, then submit, approve and publish again. Do not edit history in place.
- [ ] A new draft invalidates pending approvals for the same policy key. Confirm the previous submitted revision can no longer be approved.
- [ ] Keep `opencrm.pricing.line-rules.enabled` false. Remove any tenant added to `opencrm.pricing.managed.tenants` for the pilot.
- [ ] Do not re-enable legacy DRL as part of the rollback.
