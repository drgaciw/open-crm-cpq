# Local CRM and CPQ demo

From `frontend`, use the Angular dev server on localhost port 4200 with the gateway, PostgreSQL, Redis and the CRM, product, pricing, price book, quote, approval routing and configuration services running in local development mode. The seed uses the usual CSRF bootstrap. Use a local development database because accepting quotes can trigger downstream events on stacks with delivery enabled.

```sh
node e2e/seed-demo.mjs
node e2e/uat-demo-wizard.mjs
node e2e/uat-demo-pricing.mjs
node --test e2e/demo/*.test.mjs
```

The seed creates persistent synthetic data. It reconciles against active records in the APIs and saves checkpoints in `.ci-tmp/demo`. Use the same `--dir <directory>` for the seed and both tests to change the location. Run stages in dependency order with `--only crm`, `--only catalog` and `--only quotes` if needed. Keep the DEMO names, SKUs and quote marker reserved for this dataset. Rerunning can complete partially seeded quotes. Do not reuse these records for real business.

The catalog keeps all books nondefault and all demo rules in draft. The DEMO-NA book includes both SKU and numeric product references for catalog and quote lookups. The pricing test temporarily creates its own NA book and entry only when no regional or default book would conflict. It removes both via the API. The wizard test reads one quote per status and approval state.

Run `verify.sql` against the local opencrm database for a read-only check of counts and relationships. In PowerShell with the local Docker stack, use

```powershell
Get-Content -Raw e2e/demo/verify.sql | docker exec -i opencrm-postgres psql -X -v ON_ERROR_STOP=1 -U postgres -d opencrm
```

New quotes start on the first day of next month and carry an inclusive end date. Fresh seeds spread six accepted quotes across six opportunities and use recurring lines for contract ingestion. Replays respect the original customer order and existing lines. Earlier accepted examples can contain training, missing dates and a repeated opportunity. Use a fresh isolated database for contract delivery tests. Never publish the old demo outbox as a way to test the new fixtures.

## Browser evidence

Set `CHROMIUM_PATH` if the Playwright Chromium executable is installed outside the default location. Run `node e2e/uat-clef-mcp.mjs .ci-tmp/wizard-review` for local Playwright MCP checks. Adding `--clef` sends only the isolated synthetic wizard screenshots to Cloudflare Workers AI for review. Provide `CLOUDFLARE_API_TOKEN` through the environment, plus `CLOUDFLARE_ACCOUNT_ID` if the token can access multiple accounts. Review the JSON alongside the screenshots. Model scores are advisory.

For other live suites, `UAT_KEEP_RESIDUE=1` disables the broad SQL purge while keeping API teardown. The API refuses deletion of accepted quotes and immutable books. Use an isolated test database for workflows that must leave no such records. Mock wizard journeys are separate and run with `node e2e/uat-cpq-wizard.mjs --mode=mock`.
