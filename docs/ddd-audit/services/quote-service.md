# quote-service

Commercial proposal, revision, acceptance and lifecycle intent. Approval decisions belong to approval-routing.

Candidate roots and process managers include **Quote, LifecycleChange**.

## Validation evidence

| Dimension | Rule | Status | Evidence |
|---|---|---|---|
| boundaries | Approval writes are routed to their owner | passed | [ApprovalServiceSingleWriterTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/approval/ApprovalServiceSingleWriterTest.java) |
| aggregates | Quote lines and revisions retain composition and access rules | passed | [QuoteLineCompositionTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/lineitem/QuoteLineCompositionTest.java), [QuoteVersionAccessTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/version/QuoteVersionAccessTest.java) |
| invariants | Only valid sent quotes can be accepted and acceptance preserves the priced total | passed | [QuoteServiceValidityExpiryTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/quote/QuoteServiceValidityExpiryTest.java), [QuoteServiceAcceptTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/quote/QuoteServiceAcceptTest.java) |
| events | The two acceptance messages map a stable snapshot | passed | [QuoteAcceptedCrmMessageFactoryTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/quote/QuoteAcceptedCrmMessageFactoryTest.java), [QuoteAcceptedKafkaEventFactoryTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/quote/QuoteAcceptedKafkaEventFactoryTest.java) |
| direction | The amendment facade delegates decisions and forwards the digest | passed | [AmendmentApprovalBffTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/approval/AmendmentApprovalBffTest.java), [ApprovalBffDigestForwardingTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/approval/ApprovalBffDigestForwardingTest.java) |
| language | Lifecycle date and intent semantics survive mapping | passed | [LifecycleChangeSemanticsAndDatesTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/lifecycle/LifecycleChangeSemanticsAndDatesTest.java), [LifecycleIntentMapperAndServiceTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/lifecycle/LifecycleIntentMapperAndServiceTest.java) |
| regression | The financial fixture survives quote projection and acceptance | passed | [QuoteFinancialWireTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/quote/QuoteFinancialWireTest.java) |
| events | A committed outbox event reaches Kafka | unverified | [OutboxRelayKafkaIntegrationTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/event/OutboxRelayKafkaIntegrationTest.java) |
| aggregates | Concurrent lifecycle changes retain version checks | unverified | [LifecycleConcurrencyIntegrationTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/lifecycle/LifecycleConcurrencyIntegrationTest.java) |
| events | Flat named-seat amounts reconcile across pricing, quote acceptance and subscription replay | passed | [pricing-service/PricingFinancialWireTest](../../../backend/services/pricing-service/src/test/java/com/opencrm/pricing/execution/PricingFinancialWireTest.java), [QuoteFinancialWireTest](../../../backend/services/quote-service/src/test/java/com/opencrm/quote/quote/QuoteFinancialWireTest.java), [contract-asset-management/SubscriptionFinancialReplayTest](../../../backend/services/contract-asset-management/src/test/java/com/opencrm/contract/service/SubscriptionFinancialReplayTest.java) |

## Dependencies

- **HTTP providers** — approval-routing, configuration-engine, contract-asset-management, pricing-service
- **Declared Kafka inputs** — SUBSCRIPTION_RENEWAL_ELIGIBLE
- **Reactor libraries** — common, jev-decision, security

[Scorecard](../compliance-scorecard.md) · [Model inventory](../aggregate-catalog.json)
