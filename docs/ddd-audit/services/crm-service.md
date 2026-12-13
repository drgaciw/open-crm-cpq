# crm-service

Accounts, pipeline, engagement, guidance and CRM records. Organization represents Account and Deal represents Opportunity.

Candidate roots and process managers include **Organization, Contact, Lead, Deal, Activity, CrmFact, GuidedSellingSession**.

## Validation evidence

| Dimension | Rule | Status | Evidence |
|---|---|---|---|
| boundaries | CRM repositories belong to their modules | passed | [CrmModuleRepositoryBoundaryTest](../../../backend/services/crm-service/src/test/java/com/opencrm/crm/architecture/CrmModuleRepositoryBoundaryTest.java) |
| aggregates | Account merges respect safety checks and account hierarchy | passed | [AccountMergeSafetyTest](../../../backend/services/crm-service/src/test/java/com/opencrm/crm/merge/AccountMergeSafetyTest.java), [AccountHierarchyServiceTest](../../../backend/services/crm-service/src/test/java/com/opencrm/crm/organization/AccountHierarchyServiceTest.java) |
| invariants | Manual closure requires acceptance and valid deliveries freeze the converted amount | passed | [DealServiceTest](../../../backend/services/crm-service/src/test/java/com/opencrm/crm/deal/DealServiceTest.java), [QuoteAcceptedDealProcessorTest](../../../backend/services/crm-service/src/test/java/com/opencrm/crm/event/QuoteAcceptedDealProcessorTest.java), [DealCurrencyConverterTest](../../../backend/services/crm-service/src/test/java/com/opencrm/crm/deal/DealCurrencyConverterTest.java) |
| events | Repeated acceptance is deduplicated | passed | [QuoteAcceptedIdempotencyTest](../../../backend/services/crm-service/src/test/java/com/opencrm/crm/event/QuoteAcceptedIdempotencyTest.java), [QuoteAcceptedKafkaListenerTest](../../../backend/services/crm-service/src/test/java/com/opencrm/crm/event/QuoteAcceptedKafkaListenerTest.java) |
| direction | Module direction and visibility stay within the reviewed baseline | passed | [CrmModuleDirectionTest](../../../backend/services/crm-service/src/test/java/com/opencrm/crm/architecture/CrmModuleDirectionTest.java), [CrmModuleVisibilityAndSurfaceArchTest](../../../backend/services/crm-service/src/test/java/com/opencrm/crm/architecture/CrmModuleVisibilityAndSurfaceArchTest.java) |
| language | The shared kernel uses canonical AccountId and Money | passed | [CrmSharedKernelArchTest](../../../backend/services/crm-service/src/test/java/com/opencrm/crm/architecture/CrmSharedKernelArchTest.java), [common/AccountIdTest](../../../backend/libs/common/src/test/java/com/opencrm/common/valueobject/AccountIdTest.java) |
| regression | Manual and asynchronous closure agree on the covered valid and rejected inputs | passed | [OpportunityClosureParityTest](../../../backend/services/crm-service/src/test/java/com/opencrm/crm/deal/OpportunityClosureParityTest.java) |
| invariants | Closed and archived Opportunities resist later acceptance. A missing quote identity cannot close a record. | passed | [OpportunityClosureParityTest](../../../backend/services/crm-service/src/test/java/com/opencrm/crm/deal/OpportunityClosureParityTest.java) |
| events | Kafka and Redis converge on one win | unverified | [QuoteAcceptedDualRunIntegrationTest](../../../backend/services/crm-service/src/test/java/com/opencrm/crm/event/QuoteAcceptedDualRunIntegrationTest.java) |
| invariants | Conflicting closures and rollback preserve committed values, claims and outbox counts | unverified | [OpportunityAcceptancePersistenceIntegrationTest](../../../backend/services/crm-service/src/test/java/com/opencrm/crm/event/OpportunityAcceptancePersistenceIntegrationTest.java) |

## Dependencies

- **HTTP providers** — configuration-engine
- **Declared Kafka inputs** — QUOTE_STATUS_ACCEPTED, RENEWAL_OPPORTUNITY_CREATED
- **Reactor libraries** — audit, common, jev-decision, security

[Scorecard](../compliance-scorecard.md) · [Model inventory](../aggregate-catalog.json)
