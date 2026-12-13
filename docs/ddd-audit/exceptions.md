# DDD findings and exceptions

Each finding below refers to observed behavior or missing evidence in the current checkout. P0 is the audit priority. Existing P0s block a positive assessment for each affected service. They do not turn every unrelated pull request red. See [how to rerun the regressions](README.md#rerun-the-closure-and-pricing-regressions).

## DDD-01

**Resolved · CRM Opportunity closure.** The [processor](../../backend/services/crm-service/src/main/java/com/opencrm/crm/event/QuoteAcceptedDealProcessor.java) checks identity, archive status and terminal states before claiming a key. The [parity suite](../../backend/services/crm-service/src/test/java/com/opencrm/crm/deal/OpportunityClosureParityTest.java) runs both listeners, the processor, MapStruct mapping and currency conversion. These four previously failing cases now run on every unit build.

| Delivery | Earlier behavior | Current result |
|---|---|---|
| Delayed Kafka acceptance after manual loss | LOST changed to WON | LOST and the frozen close values survive. The outcome is `closed`. |
| Redis delivers an older, different quote after a win | The stored quote changed to the older identity | The original win and its frozen values survive. The outcome is `closed`. |
| Redis lacks a usable quote UUID and number | PROPOSAL changed to WON | The outcome is `invalid-quote`. No fallback key is reserved. |
| Kafka names an archived Opportunity | The archived record changed to WON | The outcome is `deal-not-found`. The row stays archived and unchanged. |

The [persistence tests](../../backend/services/crm-service/src/test/java/com/opencrm/crm/event/OpportunityAcceptancePersistenceIntegrationTest.java) failed five of six cases before the fix and passed all six afterward. An independent manual loss committed on a second connection invalidated the stale acceptance transaction. Its claim rolled back and retry preserved the loss. An expired inbox claim also left the original winning amount intact. The verification used PostgreSQL 18.7 and Redis 8.0.5 with the Testcontainers lifecycle and connection settings replaced in a disposable copy. The Docker profile remains outstanding. See [ADR-032](../adr/ADR-032-multi-currency-pipeline-reporting.md) and the [event runbook](../runbooks/event-operations.md).

## DDD-02

**P0 · Order orchestration.** The [command port](../../backend/services/order-service/src/main/java/com/opencrm/order/saga/port/OutboxSagaCommandPort.java) defers contract, billing and obligation work. A local dispatch record is insufficient evidence of a downstream business effect. Keep saga enablement unchanged. [Recovery evidence](../architecture-audit/recovery.md) covers order replay and compensation.

## DDD-03

**P0 · Contract evidence ownership.** [PersistedQuoteCatalogEvidence](../../backend/services/contract-asset-management/src/main/java/com/opencrm/contract/documents/PersistedQuoteCatalogEvidence.java) reads foreign schemas for legal review. The [database audit](../architecture-audit/database.md) separately records the historical approval migration and shared development role. This finding concerns ownership. It does not establish a production tenant disclosure.

## DDD-04

**Unverified · Revenue reconciliation.** The financial fixture ends at order submission and subscription schedules. There is no end-to-end comparison against persisted billing and recognized revenue in this score. Distinguish the opening monthly total from total contract value.

## DDD-05

**Unverified · Authorization.** The role-assignment service suite covers competing inserts with doubles. A real concurrent grant race on PostgreSQL and its committed event count remain unverified.

## DDD-06

**Resolved · Pricing, Quote and Subscriptions.** The same 24-month EUR sale follows two different paths through real metric calculation, quote calculation, acceptance and the outbox payload. These tests supply priced lines, simulate HTTP and storage, and deliver the captured contract as a Kafka record without a live broker. The two named-seat products carry authoritative product types. The tests do not establish which deployed catalogs supply this metadata.

| Fixture | Opening MRR | ARR | Exit ARR | TCV | ACV | Subscription result |
|---|---:|---:|---:|---:|---:|---|
| [One ramp plus one flat line](../../backend/contracts/scenarios/accepted-quote-financial.json) | 84.65 | 1,015.80 | 1,255.68 | 2,271.48 | 1,135.74 | Three periods reconcile. Redelivery preserves one subscription. A changed TCV is rejected. |
| [Two flat lines](../../backend/contracts/scenarios/flat-quote-financial.json) | 84.65 | 1,015.80 | absent | 2,031.60 | 169.30 | The [consumer test](../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/service/SubscriptionFinancialReplayTest.java) verifies two periods, a single subscription after replay and rejection of a changed TCV. |

The original consumer rejected the flat event because pricing omits exit ARR. [Quote repricing](../../backend/services/quote-service/src/main/java/com/opencrm/quote/quote/QuoteService.java) now clears any prior exit ARR when the new metrics omit it. [Quote snapshot construction](../../backend/services/quote-service/src/main/java/com/opencrm/quote/quote/AcceptedRampSnapshots.java) still supplies a typed full-term period for an authoritative fixed recurring line.

[Subscription validation](../../backend/services/contract-asset-management/src/main/java/com/opencrm/contract/service/AcceptedRampValidator.java) verifies each period first. The v1 payload has no ACV version marker. For a NEW sale with omitted exit ARR, the consumer requires one implicit period per recurring line, matching quantity and net price, and no amendment, proration, migration or continuation data. The closing rate must reconcile to opening ARR. ACV must exactly match one of the two [ADR-023](../adr/ADR-023-price-ramp-schedule-model.md) formulas rounded to cents. The flat fixture therefore supports legacy EUR 169.30 and term-years EUR 1,015.80. The consumer cannot infer which version an installation configured from v1 alone.

Explicit schedules still require exit ARR and annualized ACV. Tests reject inconsistent amounts, stale exit rates, altered quantities, changed line prices and references to existing subscriptions. No runtime defaults changed and no historical records were replayed.

## DDD-07

**Held · Price Book.** Two draft-book resolution cases in [PriceBookInternalResolutionServiceTest](../../backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/internal/PriceBookInternalResolutionServiceTest.java) remain disabled under DRG-949. Their outcomes receive no credit. The data prerequisite and hold remain in force.
