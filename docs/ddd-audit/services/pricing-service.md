# pricing-service

Commercial evaluation, contracted prices, rebates and arithmetic. Catalog units are replicated from Product.

Candidate roots and process managers include **PricingProcedure, ContractedPrice, RuleSet, RateTierSchedule, RebateProgram**.

## Validation evidence

| Dimension | Rule | Status | Evidence |
|---|---|---|---|
| boundaries | Pricing respects product authority | passed | [PricingProductAuthorityTest](../../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/execution/PricingProductAuthorityTest.java) |
| aggregates | Pricing transactions preserve the line snapshot | passed | [PriceLinesTransactionTest](../../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/lines/PriceLinesTransactionTest.java), [CommercialDecisionSnapshotServiceTest](../../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/decision/CommercialDecisionSnapshotServiceTest.java) |
| invariants | Currency rounding and amendment policies remain deterministic | passed | [CurrencyRoundingTest](../../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/currency/CurrencyRoundingTest.java), [AmendmentPricePolicyAcceptanceCriteriaTest](../../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/amendment/AmendmentPricePolicyAcceptanceCriteriaTest.java) |
| events | Catalog-unit projections process product messages | passed | [CatalogUnitReplicationConsumerTest](../../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/product/CatalogUnitReplicationConsumerTest.java) |
| direction | Advice remains separate from commercial control | passed | [AdvisoryBoundaryTest](../../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/optimization/AdvisoryBoundaryTest.java) |
| language | Arithmetic preserves currency and amount semantics | passed | [common/DddMoneyInvariantTest](../../../backend/libs/common/src/test/java/com/opencrm/common/valueobject/DddMoneyInvariantTest.java), [PricingFinancialWireTest](../../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/execution/PricingFinancialWireTest.java) |
| regression | Stored pricing inputs replay deterministically | passed | [CalculationReplayServiceTest](../../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/execution/CalculationReplayServiceTest.java), [DeterministicReplayGoldenMasterTest](../../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/execution/DeterministicReplayGoldenMasterTest.java) |
| invariants | The pricing API rejects invalid inputs | unverified | [PriceLinesStrictInputIntegrationTest](../../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/lines/PriceLinesStrictInputIntegrationTest.java) |
| invariants | Reconcile through downstream billing and recognition | unverified | [DDD-04](../exceptions.md#ddd-04) |
| events | Flat named-seat amounts reconcile across pricing, quote acceptance and subscription replay | passed | [PricingFinancialWireTest](../../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/execution/PricingFinancialWireTest.java), [quote-service/QuoteFinancialWireTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/quote/QuoteFinancialWireTest.java), [contract-asset-management/SubscriptionFinancialReplayTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/service/SubscriptionFinancialReplayTest.java) |

## Dependencies

- **HTTP providers** — approval-routing, pricebook-service
- **Declared Kafka inputs** — PRODUCT_DEFINED, PRODUCT_REVISED
- **Reactor libraries** — audit, common, rules-engine, security

[Scorecard](../compliance-scorecard.md) · [Model inventory](../aggregate-catalog.json)
