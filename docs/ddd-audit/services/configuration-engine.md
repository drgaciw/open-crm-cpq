# configuration-engine

Own configuration sessions and evaluate selections using the catalog as upstream authority.

Candidate roots and process managers include **ConfigurationSession**.

## Validation evidence

| Dimension | Rule | Status | Evidence |
|---|---|---|---|
| boundaries | Session access follows identity and product ownership | passed | [ConfigurationSessionAccessTest](../../../backend/services/configuration-engine/src/test/java/com/opencrm/configuration/session/ConfigurationSessionAccessTest.java), [ProductOwnershipClientTest](../../../backend/services/configuration-engine/src/test/java/com/opencrm/configuration/product/ProductOwnershipClientTest.java) |
| aggregates | Session defaults and required selections follow the session logic | passed | [ConfigurationSessionServiceTest](../../../backend/services/configuration-engine/src/test/java/com/opencrm/configuration/session/ConfigurationSessionServiceTest.java), [ConfigurationSessionApplyRequiredTest](../../../backend/services/configuration-engine/src/test/java/com/opencrm/configuration/session/ConfigurationSessionApplyRequiredTest.java) |
| invariants | Product rules and invalid selections are evaluated consistently | passed | [ProductRuleEvaluationCoreTest](../../../backend/services/configuration-engine/src/test/java/com/opencrm/configuration/evaluate/ProductRuleEvaluationCoreTest.java), [ConstraintSolverTest](../../../backend/services/configuration-engine/src/test/java/com/opencrm/configuration/constraint/ConstraintSolverTest.java) |
| events | Redelivery and product retirement are handled | passed | [ConfigurationEngineConsumerRedeliveryTest](../../../backend/services/configuration-engine/src/test/java/com/opencrm/configuration/event/ConfigurationEngineConsumerRedeliveryTest.java), [ProductRetiredEventConsumerTest](../../../backend/services/configuration-engine/src/test/java/com/opencrm/configuration/event/ProductRetiredEventConsumerTest.java) |
| direction | The product rule client translates boundary responses | passed | [ProductConfigurationRuleClientTest](../../../backend/services/configuration-engine/src/test/java/com/opencrm/configuration/product/ProductConfigurationRuleClientTest.java) |
| language | Configuration hashes and blank key semantics are stable | passed | [ConfigurationHasherTest](../../../backend/services/configuration-engine/src/test/java/com/opencrm/configuration/hash/ConfigurationHasherTest.java), [ConfigurationSessionBlankProductKeyTest](../../../backend/services/configuration-engine/src/test/java/com/opencrm/configuration/session/ConfigurationSessionBlankProductKeyTest.java) |
| regression | Evaluator parity and frozen bundle cases remain reproducible | passed | [ConfigurationValidateParityFixtureTest](../../../backend/services/configuration-engine/src/test/java/com/opencrm/configuration/contract/ConfigurationValidateParityFixtureTest.java), [FrozenBundleReconfigurationTest](../../../backend/services/configuration-engine/src/test/java/com/opencrm/configuration/bundlesnapshot/FrozenBundleReconfigurationTest.java) |
| boundaries | Persisted sessions remain tenant isolated | unverified | [ConfigurationSessionTenantIsolationIntegrationTest](../../../backend/services/configuration-engine/src/test/java/com/opencrm/configuration/session/ConfigurationSessionTenantIsolationIntegrationTest.java) |

## Dependencies

- **HTTP providers** — product-service
- **Declared Kafka inputs** — BUNDLE_STRUCTURE_CHANGED, PRODUCT_STATUS_RETIRED, PRODUCT_UPDATED
- **Reactor libraries** — common, security

[Scorecard](../compliance-scorecard.md) · [Model inventory](../aggregate-catalog.json)
