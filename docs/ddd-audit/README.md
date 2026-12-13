# Domain-driven design audit

**2026-12-13 · Open CRM/CPQ · integration worktree based on 528b1633a**

The [service scorecard](compliance-scorecard.md) records 110 checks across 13 services. The unit run verified 89 checks. Two P0 checks remain blocked by [deferred order dispatch](exceptions.md#ddd-02) and [foreign schema reads](exceptions.md#ddd-03). Nineteen remain unverified in the unit profile, including 16 integration checks. Five shared libraries have separate evidence requirements.

The four [Opportunity closure](exceptions.md#ddd-01) regressions and the [flat subscription pricing](exceptions.md#ddd-06) regression now run on every unit build. The audit requires fresh evidence for these cases. A passing build does not establish release readiness.

## Audit coverage

| Validation categories | Evidence and enforcement |
|---|---|
| 1, 4, 17 · Bounded contexts, ownership and context mapping | [Context map](bounded-context-map.md) and [dependencies](context-dependencies.json). Every service needs a mandate. The existing [architecture audit](../architecture-audit/README.md) checks imports, HTTP, packaging and database ownership. |
| 2, 8, 10 · Aggregate roots, behavior and repositories | [Model inventory](aggregate-catalog.json) lists 41 candidate roots and process managers, 147 JPA entities and 135 directly declared Spring Data repositories. Order uses JDBC records. [Boundary checks](boundaries.md) pin 20 selected mappings and repositories. CRM also runs ArchUnit. |
| 3, 7, 15 · Invariants, transitions and queries | [Rule catalog](invariant-catalog.json) binds checks to suites. New cases cover every non-SENT quote status, manual and asynchronous closure and duplicate acceptance. Direct mutations in recognized read-only methods fail the scan. |
| 5, 6, 16 · Transactions, domain events and consistency | [Message inventory](domain-event-catalog.json) records 67 published events, two commands and five reserved contracts. Listener bindings, ownership, single emitters, payload compatibility and registered replies are checked alongside replay, rollback and recovery tests. |
| 9, 13, 14 · Value objects, shared kernel and language | [Vocabulary](ubiquitous-language.md), library evidence, seeded money arithmetic across three currencies, and the [commercial fixtures](../../backend/contracts/scenarios/). |
| 11, 12 · Dependency direction and translation | The scan rejects direct transport imports in entities and business persistence in Gateway. Per-service evidence includes the e-signature adapter, approval facade, pricing mappings and product rule clients. |
| 18, 19, 20 · Testability, complexity and evolution | [Mutation checks](../../scripts/ddd/mutation.py), [remediation backlog](remediation-backlog.md), [ADR evidence](../architecture-audit/decisions.md) and versioned inventories. Large classes, setter access and repeated policies are review cues. |

## Reproduce from the repository root

Use Python 3.10+, JDK 25 and the repository Maven wrapper or Maven on PATH. The scripts use only the Python standard library. Run the fast checks before the build.

```bash
python3 -B -m unittest discover -s scripts/ddd
python3 -B scripts/ddd/ddd_audit.py
bash scripts/ci/run-core.sh backend-unit
```

The unit stage checks source drift, runs the reactor and matches actual module-qualified Surefire XML against the committed unit report. It rejects missing, stale, failed and unexpectedly skipped evidence. The 2026-12-13 run recorded 7,461 passes across 19 reactor projects. Only two existing DRG-949 cases were skipped.

```bash
bash scripts/ci/run-core.sh backend-integration
```

The full stage requires Docker, PostgreSQL and Kafka test images. It validates fresh unit and integration suites, emits `ci-reports/ddd-integration.md`, checks the disposable database and runs three targeted mutations. Docker daemon access was unavailable in the audit environment. The integration-only checks remain unverified. To run the mutation checks separately after warming the Maven cache, use `python3 -B scripts/ddd/mutation.py`. It builds an isolated copy, checks the control suite and requires a specific assertion failure for each changed rule. All three mutations were detected, covering draft acceptance, uncorrelated saga replies and mixed-currency arithmetic.

## Rerun the closure and pricing regressions

The focused command uses real business code with mocked transport and persistence. It should pass without flags. The full integration stage additionally exercises [database-backed closure races](exceptions.md#ddd-01).

```bash
(
  cd backend
  ./mvnw -B -fae -Punit-tests -am \
    -pl services/crm-service,services/pricing-service,services/quote-service,services/contract-asset-management,services/order-service \
    -Dsurefire.failIfNoSpecifiedTests=false \
    -Dtest=OpportunityClosureParityTest,PricingFinancialWireTest,QuoteFinancialWireTest,SubscriptionFinancialReplayTest,OrderFinancialReplayTest test
)
```

The [findings register](exceptions.md) records the original failures, fixes and remaining verification limits. Run the full unit stage before refreshing the scorecard.

## Scoring

Each service has a set of explicit checks. Weights are boundaries 20, aggregates 20, invariants 20, events 15, dependency direction 10, domain language 5 and regression evidence 10. Checks within a dimension share its weight equally. A passed check earns its share only when every cited suite ran successfully. Documented exclusions remove the dimension from the denominator. Unverified and blocked checks earn zero and stay in the denominator.

Any P0 overrides the numeric result. A service with unverified checks remains incomplete. For complete assessments, 95 or higher is excellent, 85 to below 95 compliant, 70 to below 85 requires remediation and below 70 indicates significant risk. The Gateway score covers three edge-specific checks. Do not compare its scope directly to a commercial service.

## Maintaining the audit

1. Review the business decision, service mandate, candidate roots, rule wording, test assertions and any exclusion. Use only accepted ADRs as authority. Add a failing behavioral example for a new invariant.
2. Edit `invariant-catalog.json` and the relevant tests. Review any changed architecture inputs first. For deliberate inventory changes run `python3 -B scripts/ddd/ddd_audit.py --write` and inspect the JSON diff.
3. Generate unit pages only after a fresh successful build. The command below writes the scorecard and 13 service pages. Review the diff and rerun the normal unit gate.
4. After remediation, replace the gap with required suites, remove the finding from `BLOCKERS`, and record the evidence in the findings register. Pin essential regression methods in `REQUIRED_CASES` so a filtered test run cannot hide missing evidence.

```bash
start=$(date +%s)
(cd backend && ./mvnw -B -Punit-tests verify) &&
  python3 -B scripts/ddd/ddd_audit.py --profile unit --since "$start" --write
```

## Limits

The source checks recognize repository conventions. They cannot resolve arbitrary reflection, generated accessors, query strings, indirect side effects or runtime flag combinations. The setter inventory includes Lombok annotations and field-level setters. It is not a count of publicly mutable aggregates. Root membership outside the selected mappings needs domain review. Suite-level evidence shows execution of the cited tests and cannot prove every entry point or the business correctness of a policy. The financial tests exercise known wire examples with synthetic data. No live ledger, saturation or production traffic was measured.
