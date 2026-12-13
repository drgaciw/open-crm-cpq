# Backend and Angular contract validation

The clean unit builds and browser workflows passed. Docker integration remains open. The [approved plan](../plans/2026-12-13-backend-frontend-contract-validation.md), [consumer inventory](inventory.json), [service matrix](inventory.md) and [financial, lifecycle and permission matrix](integrity.md) define the coverage below.

## Coverage on 2026-12-13

| Check | Result | What it establishes |
|---|---|---|
| Consumer discovery | 173/173 call variants, 164/164 distinct operations mapped | 150 have gateway routes, including two intentional hierarchy 404s. The remaining 14 are direct-only under documented holds. |
| Wire types | 144/144 reached named DTOs, 133/133 enum locations | The scanner compares nested request and response types with generated schemas. It records open strings, aliases and projections separately. |
| Provider snapshots | 13/13 services, 595 operations, 1,098 schemas | Compiled Spring mappings, Swagger Core models and Jackson enum comparisons. Fifteen serialized fixtures include successful and failed envelopes. The earlier catalog and waterfall snapshots remain independently checked. |
| Schema checks | 164/164 operation templates, 56 request-body operations | Route and method selection, successful and malformed JSON examples, required-field omissions and explicit nulls, and applicable format, enum and integer boundaries. Examples exercise declared shapes. Business validity requires separate tests. |
| Financial and access rules | 17/17 fixture groups | Seven pricing and calculation groups, eight lifecycle groups and two transport and authorization groups. No unexplained discrepancy or unauthorized success appeared in the exercised cases. |
| Backend unit build | 19/19 modules, 7,410 passed, 2 skipped | Clean Java 25 verify with the unit profile. Both skips belong to the existing DRG-949 price-book hold. |
| Frontend | 64/64 uncached Nx tasks and 34/34 contract tests | Fresh dependency install, one production build, 21 lint, 21 typecheck and 21 test tasks. Also passed three CI regression tests and 23 API helper tests. |
| Live browser workflows | 14/14 mandatory, 0 blocked in aggregate | Disposable local gateway and services with PostgreSQL 18, Redis 8, Angular and Chromium. A second run uses a synthetic OIDC issuer with the JWT gateway. |
| Live schema observations | 37/164 distinct operations | Successful page traffic and Playwright API fixture exchanges through the gateway. The count excludes mocks and error responses. |
| Additional browser checks | 10/10 CDK and 5/5 resilience | Controlled interception covers latency, duplicate clicks, unknown values, missing optional data, mixed results, timeouts, 503 and retry, interrupted navigation, empty state, failed saves and login redirection. |
| Docker integration | BLOCKED | Docker Desktop socket missing and local daemon permission denied. Testcontainers and the Docker PostgreSQL 16 / Redis 7 startup path remain unverified. |

### Confirmed defects and corrections

- Product text search now applies the selected product type along with category, status and tenant. Quote ramp expansion projects the returned schedule and continues to accept the older array shape.
- Explicitly published price books lock immediately in Angular. The backend rejects inverted effective periods, including partial updates that conflict with the stored bound.
- Tokenless development approval submissions can omit both identity fields. A partial identity produces a validation error. Deployed writes still require the verified tenant and requester. The quote service owns submission through the gateway.
- The envelope interceptor rejects invalid success and timestamp types. Bulk pricing suppresses a second submission while the first request is pending and restores the action on failure.
- Nested Java records now include their enclosing type in generated names. This separates request and response records such as bundle components and pricing lines. Generation fails on an unresolved name collision.
- Nx project enumeration reads JSON explicitly. The full UAT install uses the same legacy peer resolution as the frontend stage because openapi-typescript 7.13 declares a TypeScript 5 peer while the workspace uses TypeScript 6.

The fields identified in the plan are covered by the generated models and `wire-contract.spec.ts`. The work adds no new editing rights for publication, hierarchy, migration or lifecycle fields. Service-specific approval statuses and product types retain their distinct value sets.

### Browser evidence

UAT-01 through UAT-03 check lead conversion, transferred references and a calculated USD 25 × 2 line against saved totals. UAT-04 through UAT-06 cover approval authority, history, rejection, revision and the accepted-quote requirement for WON. UAT-07 through UAT-09 cover bundle constraints, a matching price-book entry and ordered mixed simulation results. UAT-10 through UAT-14 check subscription and asset visibility, persistence, stale submission, PDF retrieval and expiry followed by login.

The dev report records three identity-dependent results as BLOCKED. Only an authenticated pass for UAT-04, UAT-10 and UAT-14 can resolve those entries. The completion check rejects missing, duplicate, intercepted or failed mandatory observations. The evidence directory contains `completion.json`, `contracts/results.json`, `auth/results.json`, screenshots and sanitized event traces. The CI upload excludes service logs and raw browser archives. Each run uses a fresh database. The authenticated run verifies a separate seller and CFO, a second tenant's excluded asset, a refused suspension, the retired renewal endpoint and an unchanged subscription.

The final run captured 22 screenshots. The development fixture ledger lists one accepted quote after individual deletion attempts. Destroying the disposable database removed it. The quote save check waits for response validation before reloading, following a repeat run where Chromium discarded the response body during navigation.

## Change review

Shared quote and pricing models affect calculation, simulation, approval and detail views. The product search path runs from controller through service to tenant-filtered repository access. The price-book change affects creation, editing and publication. The shared generator feeds all 13 provider checks. CI changes affect both pull requests and full runs. These paths received targeted regressions and the full clean unit builds. GitNexus flagged shared definitions and CI entry points as Critical before editing. Some upstream queries remained partial or unknown, and several returned unrelated callers. Source inspection and test execution supplemented those results. The repeated all-scope change review included untracked files via a temporary Git index and reported Medium risk and four flows. Symbol counts varied between runs. The CLI capped the listing and full-text search was unavailable. Graph coverage remains incomplete.

## Remaining work in priority order

1. Run `bash scripts/ci/backend-integration.sh` and the default Docker UAT stage on a Docker-enabled runner. Confirm database concurrency, transaction rollback, scope across list, search and detail routes, and persistence after rejected writes. The synthetic identity provider does not establish production Entra configuration.
2. Extend live request coverage beyond the workflows listed above. The schema checks cover the inventory. There is no claim of a live positive, negative and boundary exchange for every operation. Test doubles and route checks cannot establish all persisted effects. The asset apply hold is covered by backend tests. Document retrieval exercises the quote PDF path. Full non-USD end-to-end precision remains a separate check.
3. Review 185 Medium nullability findings against actual persisted invariants before strengthening UI assumptions. The generator conservatively allows null for many Java reference fields. Fifteen Low open-enum fields and 27 Low optional aliases preserve flexible UI inputs. The 63 projections and three exact-decimal text inputs are intentional. The static comparison reports zero High or Critical findings. Pricing's existing generic 500 for malformed JSON outside renewal resolution remains pinned.
4. Recheck target-branch compatibility after initial adoption. Local main had no committed OpenAPI snapshots. Mutation tests exercise incompatible changes independently of that empty baseline. Removing `QuoteDto.observedRevision` from a copy of the generated schema triggered the compatibility check. Replacing the quote snapshot with an empty object, appending stale TypeScript and retaining an old inventory all failed their respective checks.

## Reproduction and review

From the repository root with JDK 25, Node 26 and Chromium available, run the following checks. Use the actual target ref in place of main.

```sh
(cd backend && ./mvnw -B clean verify -Punit-tests)
CONTRACT_BASE_REF=main NX_DAEMON=false NX_SKIP_NX_CACHE=true bash scripts/ci/frontend.sh
bash scripts/ci/backend-integration.sh
bash scripts/ci/frontend-uat.sh
```

For native UAT, place initdb, pg_ctl, createdb, psql and redis-server on PATH and set `UAT_NATIVE=1`. The script reserves loopback ports before use. Set `UAT_SKIP_BACKEND_BUILD=1` only with fresh packaged services. The checked-in proxy continues to target the gateway on port 8080. The stage generates its own temporary proxy and preserves gateway predicates and rewrites. No live Jev evaluation, feature flag change, NgRx migration or dual-read change is required.

Regenerate only after reviewing the contract change, then rerun the checks above.

```sh
(cd backend && ./mvnw -B -Punit-tests -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=FrontendContractTest,ProductOpenApiContractTest,PricingOpenApiContractTest \
  -DupdateFrontendContracts=true test)
(cd frontend && npm run contracts:generate && npm run contracts:check && npm run contracts:test)
```

Review the provider, generated types, inventory, consumer adapters and regression tests together. Pull requests compare against the target SHA. The full GitHub job compares the previous commit. Jenkins can use CHANGE_TARGET or CONTRACT_BASE_REF. For an incompatible change, the check prints a digest-specific path under `docs/contracts/migrations/`. Include the changed consumer, a regression spec and a decision document with populated Decision, Migration and Verification sections at heading level two. Reviewers must verify the evidence addresses the reported change.
