# Remediation backlog

Priority reflects the observed risk in this audit. The named contexts are the suggested owners. Decisions that are proposed or held keep their existing status.

| Priority | Owner | Work and closure evidence |
|---|---|---|
| P0 | Contract evidence, Product and Quote | [DDD-03](exceptions.md#ddd-03). Replace direct foreign reads with owner-issued evidence. Exercise missing, stale and wrong-tenant facts before retiring the source exception. |
| P0 | Order and downstream owners | [DDD-02](exceptions.md#ddd-02). Demonstrate actual dispatch, successful processing, duplicate handling and compensation for each required downstream step before activation. |
| P1 | Billing and recognition | [DDD-04](exceptions.md#ddd-04). Reconcile opening values, full-term amounts, amendments, credits, rounding and final ledger balances. |
| P1 | Authorization | [DDD-05](exceptions.md#ddd-05). Race two real grants with distinct transactions. Verify exactly one active assignment and the expected outbox count. |
| Held | Price Book | [DDD-07](exceptions.md#ddd-07). Revisit the two DRG-949 cases after the data decision. Do not change the existing hold during an audit. |
| P1 | Service owners | Run the integration profile with PostgreSQL and Kafka. Trace all six [unlisted HTTP pairs](../architecture-audit/http.md) to their decisions and translators. |
| P2 | Domain maintainers | Review exposed setters, status call sites, duplicated commercial rules, large workflows and missing root classifications. Add a behavior test before moving policy. |

## Review order for large workflows

The December 2026 source review found QuoteService, QuoteToRevenueSagaEngine, AmendmentWorkflow and PricingExecutionService among the largest classes. Start with acceptance recalculation, reply correlation, amendment application and repeated metric calculations. Compare each rule to the owner in the [context map](bounded-context-map.md). A high line count alone is insufficient reason to split a class.

## Completed regressions

- [DDD-01](exceptions.md#ddd-01) protects existing Opportunity closures, archive status and the quote identity requirement. Six persistence scenarios also exercise rollback and version conflicts.
- [DDD-06](exceptions.md#ddd-06) reconciles accepted flat pricing while preserving the stepped pricing checks. Both original wire fixtures are unchanged.
