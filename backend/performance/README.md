# CRM and CPQ scale checks

From the repository root, with Docker, JDK 25 and Node installed, run

```sh
(cd backend && ./mvnw -B -DskipTests -Djacoco.skip=true -pl services/crm-service -am package)
node backend/performance/scale.mjs small
```

Choose one fixed profile. All data is synthetic and disposable.

| Profile | Accounts | Contacts | Leads | Opportunities | Products | Quotes | Lines |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| small | 50 | 150 | 100 | 75 | 60 | 60 | 180 |
| medium | 1,000 | 5,000 | 10,000 | 5,000 | 1,000 | 10,000 | 100,000 |
| large | 25,000 | 125,000 | 250,000 | 100,000 | 50,000 | 250,000 | 2,500,000 |

Each run creates an internal Docker network, PostgreSQL, Redis and a CRM service with no published ports. The script applies the product and quote SQL migrations and lets CRM run its own Flyway migrations. It checks the counts, verifies one joined quote, prints its query plan, warms four list APIs, restarts only the disposable database and checks line retention and CRM health. Cleanup removes the containers, anonymous volumes and network. If interrupted, identify the exact run by its printed network name and the `opencrm.quality` label before cleaning up.

The k6 smoke test uses five virtual users for 20 seconds. It rotates across the first page of accounts, contacts, leads and opportunities. Every response must contain 20 persisted rows, HTTP failures must be zero and aggregate p95 must stay below 100 ms. Results depend on the host. The quote and product checks exercise database joins only. Capacity, sustained traffic, concurrent writes and CPQ API response times need separate measurements.

## Where the checks run

- The frontend CI stage runs the Node harness tests including the scale profile definitions. Backend unit tests include deterministic pricing properties. Docker integration tests run separately.
- The full frontend UAT stage runs CDK checks, mocked CPQ wizard and pricing simulations, and wizard resilience with axe. To repeat locally, install axe-core 4.13.0 under a temporary prefix and point `AXE_PATH` at its `node_modules/axe-core/axe.min.js`. From `frontend`, run `node e2e/uat-wizard-resilience.mjs` against the local Angular server. Only the optional `--clef` switch sends synthetic progress crops to Workers AI.
- The extended quality workflow runs medium and large independently on Sundays, on version tags and on manual dispatch. It also runs targeted mutation probes. See `scripts/verification/PricingMutationProbe.java` for prerequisites and run `node tools/wizard-mutations.mjs` from an installed frontend workspace for the Angular probes. These tests measure detection of the listed defects only.
