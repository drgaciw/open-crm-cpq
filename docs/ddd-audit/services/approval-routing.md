# approval-routing

Own approval requests, routing, exceptions, decision records and commercial policy.

Candidate roots and process managers include **ApprovalRequest, ApprovalMatrix, CommercialPolicy, DecisionRecord**.

## Validation evidence

| Dimension | Rule | Status | Evidence |
|---|---|---|---|
| boundaries | Decision authority stays separate and requests are isolated | passed | [CommercialAuthoritySeparationTest](../../../backend/services/approval-routing/src/test/java/com/opencrm/approval/service/CommercialAuthoritySeparationTest.java), [ApprovalIsolationTest](../../../backend/services/approval-routing/src/test/java/com/opencrm/approval/isolation/ApprovalIsolationTest.java) |
| aggregates | Superseding a request respects its lifecycle | passed | [ApprovalRequestSupersedeTest](../../../backend/services/approval-routing/src/test/java/com/opencrm/approval/domain/ApprovalRequestSupersedeTest.java) |
| invariants | Approval is bound to the pricing digest and per-period requirements | passed | [ApprovalDigestBindingAndPerPeriodUnionTest](../../../backend/services/approval-routing/src/test/java/com/opencrm/approval/service/ApprovalDigestBindingAndPerPeriodUnionTest.java), [ApprovalRefVerificationServiceTest](../../../backend/services/approval-routing/src/test/java/com/opencrm/approval/service/ApprovalRefVerificationServiceTest.java) |
| events | Discount requests and decision projections handle their events | passed | [DiscountApprovalEventConsumerTest](../../../backend/services/approval-routing/src/test/java/com/opencrm/approval/event/DiscountApprovalEventConsumerTest.java), [DecisionRecordEventConsumerTest](../../../backend/services/approval-routing/src/test/java/com/opencrm/approval/decision/DecisionRecordEventConsumerTest.java) |
| direction | Amendment approval translates quote facts | passed | [Oq17QuoteFactsTest](../../../backend/services/approval-routing/src/test/java/com/opencrm/approval/amendment/Oq17QuoteFactsTest.java), [AmendmentApprovalDecisionWiringTest](../../../backend/services/approval-routing/src/test/java/com/opencrm/approval/amendment/AmendmentApprovalDecisionWiringTest.java) |
| language | Tier mapping preserves commercial meaning | passed | [QuoteApprovalTierMapperTest](../../../backend/services/approval-routing/src/test/java/com/opencrm/approval/service/QuoteApprovalTierMapperTest.java) |
| regression | Policy evaluation and route gating have isolated coverage | passed | [QuotePolicyEvaluatorTest](../../../backend/services/approval-routing/src/test/java/com/opencrm/approval/domain/QuotePolicyEvaluatorTest.java), [MatrixRouteGatingTest](../../../backend/services/approval-routing/src/test/java/com/opencrm/approval/service/MatrixRouteGatingTest.java) |
| events | Duplicate discount requests are idempotent and decided requests survive | unverified | [DiscountApprovalKafkaIntegrationTest](../../../backend/services/approval-routing/src/test/java/com/opencrm/approval/event/DiscountApprovalKafkaIntegrationTest.java) |

## Dependencies

- **HTTP providers** — contract-asset-management, quote-service
- **Declared Kafka inputs** — APPROVAL_GRANTED, APPROVAL_REJECTED, DISCOUNT_APPROVAL_REQUIRED, RAMP_APPROVAL_BINDING_CHANGED
- **Reactor libraries** — audit, common, jev-decision, security

[Scorecard](../compliance-scorecard.md) · [Model inventory](../aggregate-catalog.json)
