# Backend architecture audit

**2026-12-13 • Open CRM/CPQ • baseline 528b1633a**

The highest-priority open findings are shared database access, the legal-review dependency on other schemas, service callbacks outside ADR-017 and deferred saga dispatch. The automated checks detect new drift against the reviewed inventory. A passing check does not approve existing exceptions or establish release readiness.

## What changed

- Renewal pricing now uses the configured Price Book base URL with a local default of 8089. The previous default selected Product on 8083. An explicit as-of override still wins. Guided selling and batch price resolution use the shared five-second connect and 30-second read limits.
- Order replies must reference a recorded dispatch for the same tenant, saga, direction, step, attempt and command UUID before claiming an inbox key or buffering a reply. Wrong-command and early-attempt tests reproduced both defects before the fix. The saga enablement flag is unchanged.
- The API generator now rejects persistence entities in the resolved schema graph. Five [service-only OpenAPI snapshots](../../backend/contracts/internal/) add 13 handlers and 56 schemas. The existing authorization snapshot covers the other four internal handlers. The migration gate for the new snapshots checks for Java changes and a regression test in a service that calls the provider. Reviewers still need to check that the changed client and assertions cover the specific operation.
- The [architecture overview](../ARCHITECTURE.md) now includes Order and Authorization. [Decision coverage](decisions.md) records 29 accepted, five proposed and two superseded decisions. Changes to a numbered decision's status or its cited evidence trigger review.

## Evidence and scope

| Area | Result | What remains |
|---|---|---|
| 01–02 Service and domain boundaries | [13 services and five libraries](service-catalog.json) checked for duplicate ports, package ownership, Maven cycles, service dependencies, undeclared imports and direct controller repository access. | One explicit signature webhook repository read. Review any new coupling. Static scans cover repository conventions and cannot resolve all reflective or dynamically assembled dependencies. |
| 03, 06, 12 Persistence, tenant isolation and migration | [208 migrations, 11 owners](database.md) verified on fresh native PostgreSQL 18.7. A second migrate applied zero changes. Two tenant constraints exercised. | Upgrade populated databases, verify deployed principals, run PostgreSQL 16 container tests and assess third-party schemas. |
| 04 Internal APIs | [44/44 client operations](http.json) mapped across 12 directed service pairs. Compiled and source inventories agree on 17/17 internal handlers. | Provider schemas cover nested fields. Arbitrary Java serialization adapters, runtime call reachability, older deployed consumers and untyped responses need independent verification. |
| 05 Access and identity | Existing security fitness suite and [role matrix](../contracts/integrity.md) plus separate browser identities for seller and reviewer. | The isolated issuer cannot validate production identity configuration. Account ownership policy remains proposed. |
| 07–11 Transactions, Kafka, resilience, finance and concurrency | [Recovery tests](recovery.md) cover lost acknowledgement, duplicates, compensation, out-of-order replies and preservation of amounts. 26/26 order integration cases passed on PostgreSQL 18.7 with only the container lifecycle replaced in a scratch copy. | Live Kafka failover, simultaneous database/broker failure, end-to-end billing reconciliation and dependency saturation remain open. |
| 13–14 Observability and performance | Ten live services reported UP. All 300 gateway reads echoed their supplied correlation ID. See the measurements below. | No production SLO has been assumed. Distributed trace stitching, production-size data, concurrency and saturation remain unmeasured. |
| 15 Deployment | All 13 Spring Boot jars checked for their owned launch class, Actuator and absence of packaged peer-service jars. Eleven services have Dockerfiles. | Order and Authorization lack their own Dockerfiles. AI, Order and Authorization are outside the ten-service browser stack. Distinct release and rollback tests remain open. |
| 16–17 Regression prevention | The unit stage runs the inventory checks and negative fixtures. The [ADR index](decisions.md) checks decision status and evidence presence. | An evidence reference does not prove every clause. Future architectural changes require review of the cited ADRs. |

### Validation run

- Java 25 unit verification across 19 reactor projects, including the parent, recorded 7,417 passes, two existing DRG-949 skips and zero failures. The unit profile excludes Docker integration cases.
- The fast architecture checks include 16 discovery, evidence, contract and probe tests plus seven database tests. Frontend compatibility passed against all 15 baseline snapshots and all 35 contract tests passed.
- Native isolated UAT passed 14/14 mandatory workflows, 10/10 CDK checks and 5/5 resilience scenarios using PostgreSQL 18, Redis 8 and a local test issuer. A first run timed out capturing a screenshot after successful reauthentication. The repeat run required a visible Quotes heading and completed the capture.
- The full Docker integration stage stopped at daemon discovery. The Desktop socket was absent and the local daemon denied access. Native evidence does not exercise the container harness or verify Kafka delivery.

### Gateway read baseline

Each route used one warm-up followed by 100 sequential reads of the first page with size one on disposable development data. The client opens a new loopback connection per request. Values are nearest-rank milliseconds including connection setup. CI retains only counts, status and latency statistics in `architecture.json`.

| Route | p50 | p95 | p99 | Correlation IDs matched |
|---|---:|---:|---:|---:|
| /api/v1/organizations | 13.74 | 17.11 | 19.44 | 100/100 |
| /api/v1/quotes | 15.94 | 19.55 | 22.31 | 100/100 |
| /api/v1/products | 11.71 | 13.84 | 14.13 | 100/100 |

Set `UAT_READ_P95_MS` only when a runner-specific budget has been agreed. Health, envelope validity and correlation remain mandatory without a latency budget.

## Prioritized remediation

1. **P0, data ownership.** Replace the direct legal-review reads with owner-supplied, tenant-authorized evidence. Rehearse populated approval backfill and separate runtime roles before reducing shared permissions. The shared development principal could read 224 of 246 tables. No production grants or applied migrations were changed.
2. **P0, synchronous dependencies.** [Review six unlisted pairs](http.md), the two extra AI gateway operations and the possible approval–quote cycle. Trace amendments with synthetic tenants before formalizing or removing a callback. Default URLs imply one possible cycle and optional URLs raise that count to four. The audit does not establish recursive execution.
3. **P0, recovery.** Verify actual downstream contract, billing and obligation dispatch before enabling orchestration. Prove that broker redelivery after an acknowledgement and database rollback has one business effect. Keep held asset writes and relay settings unchanged.
4. **P1, deployment and load.** Exercise roll-forward and rollback against earlier clients and populated schemas. Test connection exhaustion, dependency failure, cache loss, throughput, tracing and recovery against agreed budgets.

## Reproduce from the repository root

Use Python 3.10+, JDK 25 and the repository Maven wrapper. The browser stage additionally requires Node 26 and Playwright Chromium. The integration stage requires Docker and unzip.

```sh
python3 -B -m unittest discover -s scripts/architecture -p '*test*.py'
python3 -B scripts/architecture/database-test.py
python3 -B scripts/architecture/architecture.py
python3 -B scripts/architecture/http_inventory.py
python3 -B scripts/architecture/database.py
bash scripts/ci/run-core.sh backend-unit
bash scripts/ci/run-core.sh backend-integration
bash scripts/ci/run-core.sh frontend-uat
```

For a disposable native database check after packaging, follow [the PostgreSQL instructions](database.md). For native browser validation, follow [the contract report](../contracts/validation.md#reproduction-and-review). Keep the gateway proxy and feature holds unchanged.

Review the diff before refreshing any baseline. Use the [Java contract generation command](../contracts/validation.md#reproduction-and-review) for schema changes, then run `python3 scripts/architecture/architecture.py --write` or `python3 scripts/architecture/http_inventory.py --write` only for the intended inventory. Re-run all gates after review. The ADR-008 exceptions are pinned to their source digests and require explicit review if edited.
