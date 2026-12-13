# Backend-to-Frontend Contract Validation and Remediation

## Running this plan again

Start with the [validation report and commands](../contracts/validation.md#reproduction-and-review), [API inventory](../contracts/inventory.md) and [business rules and role matrix](../contracts/integrity.md). The approved plan below preserves the original baseline and planning constraints. For a new run, record the current commit, target branch and uncommitted changes. Recalculate coverage from the current inventory and rerun the gates before deciding which fixes still apply.

1. Use Java 25 and Node 26. Install frontend dependencies with `npm ci --legacy-peer-deps` in `frontend/`, then run `npx playwright install chromium` there.
2. From the repository root, run the [validation commands](../contracts/validation.md#reproduction-and-review). Set `CONTRACT_BASE_REF` to the intended target commit. Check for drift before regenerating anything. Use an isolated worktree and disposable services.
3. Reproduce confirmed failures, follow the repository's impact checks and remediation loop, then rerun the affected checks and full suite. Keep blocked tests open until their prerequisites are available.
4. Save a dated report with the denominators in section 4. Check `ci-reports/frontend-uat/completion.json` alongside both profile reports. Require all 14 mandatory passes, all resilience checks and a successful Docker integration run before closing the plan.

---

## 1. Objective

Establish reliable, continuously verified compatibility between the Java 25 backend and Angular 22 frontend across CRM and CPQ.

Extend the existing OpenAPI-generated catalog and pricing contracts to all frontend-consumed APIs. Identify and fix confirmed incompatibilities, validate business workflows, and prevent regressions through automated CI checks.

### Current baseline

| Capability | Current state |
|---|---|
| Backend clean build | 19 modules passing |
| Backend unit tests | 7,379 passing |
| Frontend build, lint, typecheck and tests | 64 Nx tasks passing |
| Generated OpenAPI contracts | Catalog products and pricing waterfall |
| Automated contract drift detection | Implemented for generated contracts |
| Complete cross-service type safety | Pending |
| Full-stack browser validation | Pending |
| Docker integration testing | Pending environment availability |

Preserve all existing uncommitted fixes and use them as the implementation baseline.

## 2. Execution phases

### Phase 1 — Complete API and contract inventory

**Priority P0**

Build a machine-readable inventory of every frontend-consumed API.

- Discover Angular HTTP clients, shared CRUD services, interceptors and dynamically constructed endpoints.
- Extract backend controller mappings, request parameters, request bodies, response DTOs and validation annotations.
- Resolve gateway routes, aliases, rewrites and service ownership.
- Identify frontend transformations, response normalization and intentionally partial projections.
- Compare serialized Java properties against TypeScript types, including nested collections, records, enums and nullability.
- Document unsupported, unused and intentionally excluded fields separately.

Classify every discrepancy.

| Severity | Definition |
|---|---|
| Critical | Financial corruption, unauthorized access, tenant leakage or invalid lifecycle transitions |
| High | Incompatible request, response, endpoint, enum or required field |
| Medium | Missing functionality, incorrect display or inconsistent validation |
| Low | Maintainability issue or redundant declaration |
| Intentional | Documented projection, compatibility behavior or architectural hold |

**Deliverables**

- API inventory.
- Domain-by-domain compatibility matrix.
- Prioritized remediation backlog.
- Initial contract coverage report.

**Exit criteria:** Every frontend API call is mapped to a backend owner or explicitly classified as unresolved.

---

### Phase 2 — Extend generated contracts and type safety

**Priority P0**

Reuse the implemented Swagger Core, Jackson and `openapi-typescript` pipeline.

Generate service-specific OpenAPI snapshots and TypeScript contracts in the following order.

| Wave | Domain | Contracts |
|---|---|---|
| 2A | Quotes | Headers, lines, revisions, continuation, ramp schedules |
| 2B | Pricing | Contexts, results, financial metrics, audit, bulk simulations |
| 2C | Approvals | Inbox, decisions, history, comments and approval submissions |
| 2D | Price Books | Books, entries, effective dates and publication versions |
| 2E | Opportunities | CRUD, stages, readiness, pipeline and lifecycle |
| 2F | CRM | Leads, accounts, contacts, activities and dashboard |
| 2G | Products | Attributes, bundles, options, catalog versions and configuration |
| 2H | Rules | Rules, rule sets, evaluations and pricing customers |
| 2I | Contracts and Assets | Authorized read models, subscriptions, assets and amendment projections |
| 2J | Supporting services | Documents, authorization and advisory response contracts |

For each wave:

1. Add failing compatibility tests before remediation.
2. Generate schemas from compiled Java models.
3. Validate serialization using representative Jackson payloads.
4. Generate TypeScript interfaces and runtime enum values.
5. Replace duplicated handwritten wire declarations.
6. Preserve deliberate frontend presentation models through explicit adapters.
7. Run affected type checks, lint and unit tests.
8. Verify deliberately stale contracts fail validation.

Keep service-specific enums separate where their meanings differ.

#### Previously identified fields to investigate

| Domain | Fields |
|---|---|
| Leads | `qualifiedAt` |
| Accounts | `parentOrganizationId` |
| Price Books | `costBookId`, `publishedAt`, `versionNumber`, `status` |
| Price Book Entries | `effectiveStartDate`, `effectiveEndDate`, `unitOfMeasure` |
| Pricing | `pricingDate`, `termStartDate`, `pricedPeriods`, `contractedPrice` |
| Financial Metrics | `exitArr`, `marginFraction`, `marginSource` |
| Quotes | `continuationOperation`, `observedRevision`, `subscriptionEffectiveDate` |
| Quote Lines | `hybridMigration`, `initialProration`, `sourceSubscriptionLineUuid` |

Verify each omission against actual consumers before changing the frontend. Adding a field to a wire contract does not automatically authorize exposing a new UI capability.

**Exit criteria:** Every consumed wire model has generated coverage or a documented, tested exception.

---

### Phase 3 — HTTP and runtime contract validation

**Priority P0/P1**

Validate the complete request and response path through the gateway.

| Validation | Required scenarios |
|---|---|
| Endpoint mapping | URL, HTTP method, path variables, gateway rewrites |
| Request bodies | Required fields, omitted properties, explicit nulls, nested objects |
| Query parameters | Filtering, sorting, pagination, encoding and defaults |
| Response envelopes | `ApiResponse<T>`, arrays, pagination and empty responses |
| Error handling | 400, 401, 403, 404, 409, 422, 429, 500 and 503 where applicable |
| Data formats | UUIDs, dates, timestamps, decimals and numeric identifiers |
| Serialization | Create, retrieve, update and reload with field-level comparison |
| Concurrency | Stale versions, duplicate submissions and conflicting updates |
| Bulk operations | Mixed success, failure isolation and result ordering |
| Compatibility | Removed fields, narrowed types, changed required fields and enum drift |

#### Implementation

- Extend generated schemas with frontend-consumed endpoint operations.
- Add backend MockMvc and WebTestClient contract tests.
- Add Angular `HttpTestingController` tests using backend-generated fixtures.
- Exercise shared interceptors with serialized success and failure envelopes.
- Verify runtime payloads against schemas in integration tests.
- Test malformed responses and unavailable-service fallbacks.
- Preserve existing gateway ownership and proxy configuration.

**Exit criteria:** All mapped endpoints pass positive, negative and boundary contract tests.

---

### Phase 4 — Business rules, financial integrity and authorization

**Priority P0**

#### 4A. Financial accuracy

Validate the following against authoritative backend calculations and independently defined expected results.

- List, unit, contracted and final prices.
- Discounts, surcharges, taxes and currency conversions.
- Currency-specific precision and rounding.
- ARR, ACV, TCV and margin calculations.
- Proration, ramp periods and escalation.
- Effective-dated pricing and price-book selection.
- Renewal, amendment and migration pricing.
- Single and bulk simulator consistency.
- Values preserved after save and reload.

Use decimal-safe reference calculations. Apply the backend's documented rounding policy and currency scale, with explicit tests for high-precision and boundary values.

#### 4B. Lifecycle integrity

| Workflow | Validation |
|---|---|
| Lead qualification | Required facts and permitted conversion |
| Opportunity progression | Valid stages, readiness and loss reasons |
| Opportunity WON | Accepted quote prerequisite |
| Quote submission | Configuration preflight and expected version |
| Approval | Server-derived tiers, authorized decisions and history |
| Quote acceptance | Valid state transitions and downstream records |
| Product retirement | Eligibility and dependency restrictions |
| Price-book publication | Versioning, immutability and effective periods |
| Contracts and Assets | Authorized reads and enforcement of current lifecycle holds |

Test both valid transitions and rejected transitions. Confirm rejected operations leave persisted data unchanged.

#### 4C. Authorization and tenant isolation

- Compare visible UI actions with backend access rules.
- Verify anonymous, authenticated, authorized and unauthorized users.
- Validate tenant ownership using isolated synthetic tenants.
- Confirm restricted operations are rejected by the backend.
- Validate expired sessions, CSRF handling and access-denied messages.
- Verify approval actions respect role and server-derived authority.
- Confirm list, detail and search results remain tenant-scoped.

**Exit criteria:** No unexplained financial discrepancies, unauthorized operations or invalid lifecycle transitions.

---

### Phase 5 — Playwright end-to-end UAT and resilience

**Priority P0/P1**

Extend the existing Playwright UAT framework and reuse its fixtures, workflows, service preflight checks and evidence reporting.

#### Environment

Create an isolated test environment with:

- PostgreSQL and Redis.
- Gateway and CRM services.
- Product, pricing, price-book and quote services.
- Configuration engine and approval routing.
- Contract/asset management and document generation where required.
- Angular frontend connected through the gateway.

Use isolated ports and synthetic test data. Preserve other agents' running services and existing worktrees.

#### Critical browser workflows

| ID | Workflow | Expected result |
|---|---|---|
| UAT-01 | Lead → Account → Contact → Opportunity | Relationships and transferred values persist |
| UAT-02 | Opportunity → Quote → Product selection | Correct customer, product and opportunity references |
| UAT-03 | Quote → Calculate | UI totals reconcile with persisted backend calculations |
| UAT-04 | Quote → Submit → Approve | Correct role restrictions, versions and history |
| UAT-05 | Quote → Reject → Revise | Valid rejection and revision behavior |
| UAT-06 | Accepted Quote → Opportunity WON | Accepted-quote requirement enforced |
| UAT-07 | Product → Bundle → Configuration | Valid options and dependency constraints |
| UAT-08 | Price Book → Pricing Simulation | Correct effective price and currency |
| UAT-09 | Bulk Pricing Simulation | Independent outcomes and stable ordering |
| UAT-10 | Contracts and Assets | Authorized read behavior and held mutations remain blocked |
| UAT-11 | Save → Reload → Edit | Field-level persistence and serialization integrity |
| UAT-12 | Concurrent editing | Stale changes rejected with recoverable feedback |
| UAT-13 | Document generation | Correct request, status and retrieval |
| UAT-14 | Session expiration | Appropriate authentication recovery |

#### Resilience scenarios

Use controlled browser network interception and isolated test fixtures to exercise:

- Slow responses and timeouts.
- Service unavailability.
- Partial bulk failures.
- Empty lists and missing optional fields.
- Unexpected enum values.
- Duplicate clicks and repeated submissions.
- Interrupted navigation and failed saves.

#### Evidence requirements

Record each scenario as `PASS`, `FAIL`, `BLOCKED` or `GAP`.

The existing strict UAT mode counts failures but can leave blocked workflows outside its failure total. Add a completion check requiring every mandatory workflow to have an explicit passing result.

Produce JSON reports, sanitized request evidence, screenshots and failure traces. Clean up only test-owned records and infrastructure.

**Exit criteria:** Every mandatory workflow passes against its required live services. Blocked workflows remain outstanding.

---

### Phase 6 — CI enforcement and regression prevention

**Priority P0/P1**

Integrate validation through the existing CI stage architecture.

| Check | Pull request | Full/nightly |
|---|---|---|
| Backend unit tests | Required | Required |
| Java/OpenAPI schema drift | Required | Required |
| Generated TypeScript drift | Required | Required |
| Frontend build, lint and typecheck | Required | Required |
| Frontend unit and contract tests | Required | Required |
| Endpoint coverage inventory | Required | Required |
| Breaking API change detection | Required | Required |
| Docker integration tests | Existing integration triggers | Required |
| Full-stack Playwright workflows | — | Required |
| Financial reconciliation | Fixture-based | Live and fixture-based |
| Resilience scenarios | Deterministic tests | Full suite |

Extend the existing CI contract and stage scripts without introducing new runner infrastructure.

Add backward-compatibility checks against the target branch for:

- Removed endpoints and properties.
- Changed HTTP methods.
- Newly required request fields.
- Incompatible response types.
- Removed or changed enum values.
- Changed nullability and identifier formats.

Require intentional incompatible changes to include coordinated consumer changes, migration evidence and documented compatibility decisions.

**Exit criteria:** A deliberately introduced incompatible API change reliably fails the appropriate CI check.

## 3. Implementation and remediation process

Execute each domain using a test-driven remediation loop.

1. Inspect the implementation and confirm the discrepancy.
2. Run GitNexus upstream impact analysis before editing.
3. Record affected callers, execution flows and risk.
4. Add a failing regression test.
5. Implement the smallest compatible correction.
6. Regenerate affected contracts.
7. Run focused backend and frontend checks.
8. Execute applicable browser workflows.
9. Run the complete regression suite.
10. Review graph changes before committing.

Organize work into independent domain batches with one writer per checkout. Preserve previously completed fixes throughout the program.

### Remediation policy

- Fix confirmed defects during their corresponding phase.
- Leave false positives untouched.
- Preserve backward compatibility whenever possible.
- Document intentional differences and their justification.
- Escalate changes requiring new business rules or architectural decisions.
- Keep generated files reproducible from their source contracts.

## 4. Deliverables and reporting

Produce the following artifacts:

| Deliverable | Purpose |
|---|---|
| API contract inventory | Complete consumer-to-provider mapping |
| Compatibility matrix | Coverage and outstanding discrepancies |
| Generated TypeScript contracts | Shared, reproducible wire types |
| Backend serialization tests | Java-to-JSON correctness |
| Frontend contract tests | JSON-to-TypeScript compatibility |
| Financial reconciliation suite | Monetary and calculation integrity |
| Role and permission matrix | UI and backend authorization alignment |
| Playwright UAT suite | End-to-end workflow evidence |
| CI regression checks | Prevention of future contract drift |
| Final validation report | Results, defects, exclusions and residual risks |

Track coverage using explicit denominators for discovered endpoints, consumed DTOs, enum sets, mandatory workflows and business rules.

## 5. Definition of done

| Acceptance criterion | Target |
|---|---:|
| Frontend-consumed endpoints inventoried | 100% |
| Consumed DTOs generated or explicitly verified | 100% |
| Consumed enum sets verified | 100% |
| Unexplained contract mismatches | 0 |
| Outstanding critical/high defects | 0 |
| Financial reconciliation discrepancies | 0 |
| Unauthorized successful operations | 0 |
| Mandatory workflows passing | 100% |
| Mandatory workflows blocked | 0 |
| Backend clean build | Pass |
| Frontend clean build | Pass |
| Docker integration suite | Pass |
| Automated contract drift detection | Pass |
| Unclassified validation failures | 0 |

## 6. Assumptions and constraints

- Execute all six phases, beginning with Quotes, Pricing, Approvals and Opportunities.
- Fix confirmed compatibility defects as they are discovered.
- Keep fast validation checks on pull requests and full-stack workflows in full/nightly CI.
- Preserve ADR-005 dual-read behavior, NgRx restrictions, asset lifecycle holds and existing Jev feature flags.
- Validate held capabilities through their expected restricted behavior.
- Keep the committed frontend proxy targeting the gateway on port 8080.
- Use deterministic UAT by default, with live Jev evaluation excluded unless explicitly authorized.
- Docker availability is a prerequisite for full integration validation. Its current accessibility remains unverified following the earlier Docker access failure.
- No execution, source changes or commits are part of this planning step.
