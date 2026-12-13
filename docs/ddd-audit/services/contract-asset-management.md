# contract-asset-management

Contracts, subscriptions, amendments, installed assets, usage and signatures. Asset is a distinct context hosted here.

Candidate roots and process managers include **ContractHeader, Asset, Subscription, AmendmentDocument, SignatureEnvelope, MeterDefinition, UsageRecord**.

## Validation evidence

| Dimension | Rule | Status | Evidence |
|---|---|---|---|
| boundaries | Document application enforces tenant and customer provenance | passed | [DocumentApplyTenantGuardTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyTenantGuardTest.java), [DocumentApplyCustomerAccountGuardTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/DocumentApplyCustomerAccountGuardTest.java) |
| aggregates | Asset transitions and supersede chains preserve lifecycle constraints | passed | [AssetLifecycleTransitionsTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/asset/AssetLifecycleTransitionsTest.java), [AssetSupersedeChainTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/asset/AssetSupersedeChainTest.java) |
| invariants | Asset writes remain held and usage periods follow the pricing policy | passed | [AssetLifecycleApplyHoldTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/documents/apply/AssetLifecycleApplyHoldTest.java), [UsagePeriodRateCalculatorTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/usage/rating/UsagePeriodRateCalculatorTest.java) |
| events | Quote acceptance respects tenant provenance and routing | passed | [QuoteAcceptedTenantProvenanceConsumerTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/event/QuoteAcceptedTenantProvenanceConsumerTest.java), [QuoteAcceptedEventRoutingTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/event/QuoteAcceptedEventRoutingTest.java) |
| direction | Signature provider types stay inside the translation adapter | passed | [ESignatureProviderAdapterAclBoundaryTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/signature/acl/ESignatureProviderAdapterAclBoundaryTest.java) |
| language | Asset account identifiers and subscription model classifications are valid | passed | [AssetAccountIdTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/asset/AssetAccountIdTest.java), [SubscriptionModelClassifierTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/service/SubscriptionModelClassifierTest.java) |
| regression | The financial fixture replays through the subscription path | passed | [SubscriptionFinancialReplayTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/service/SubscriptionFinancialReplayTest.java) |
| boundaries | Legal review gets quote and product evidence through their owners | open P0 | [DDD-03](../exceptions.md#ddd-03) |
| events | Broker redelivery creates one subscription | unverified | [QuoteAcceptedSubscriptionKafkaIntegrationTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/event/QuoteAcceptedSubscriptionKafkaIntegrationTest.java) |
| aggregates | Cross-tenant reads cannot expose an asset | unverified | [AssetReadCrossTenantIntegrationTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/asset/AssetReadCrossTenantIntegrationTest.java) |
| events | Flat named-seat amounts reconcile across pricing, quote acceptance and subscription replay | passed | [pricing-service/PricingFinancialWireTest](../../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/execution/PricingFinancialWireTest.java), [quote-service/QuoteFinancialWireTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/quote/QuoteFinancialWireTest.java), [SubscriptionFinancialReplayTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/service/SubscriptionFinancialReplayTest.java) |

## Dependencies

- **HTTP providers** — approval-routing
- **Declared Kafka inputs** — QUOTE_STATUS_ACCEPTED
- **Reactor libraries** — audit, common, security

[Scorecard](../compliance-scorecard.md) · [Model inventory](../aggregate-catalog.json)
