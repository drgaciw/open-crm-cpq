# ai-service

Own agent work, decision support and local audit. Other services own their business records.

Candidate roots and process managers include **AgentTask**.

## Validation evidence

| Dimension | Rule | Status | Evidence |
|---|---|---|---|
| boundaries | AI does not own CRM, quote or approval entities | passed | [AiServiceAggregateOwnershipBoundaryTest](../../../backend/services/ai-service/src/test/java/com/opencrm/ai/boundary/AiServiceAggregateOwnershipBoundaryTest.java) |
| aggregates | Tasks follow their queue lifecycle | passed | [AgentTaskServiceTest](../../../backend/services/ai-service/src/test/java/com/opencrm/ai/task/AgentTaskServiceTest.java) |
| invariants | Policy and outcome validators enforce the decision boundary | passed | [PolicyExecutionTest](../../../backend/services/ai-service/src/test/java/com/opencrm/ai/selection/execution/PolicyExecutionTest.java), [OutcomeValidationServiceTest](../../../backend/services/ai-service/src/test/java/com/opencrm/ai/decision/OutcomeValidationServiceTest.java) |
| direction | Tool calls remain behind the client boundary | passed | [CpqAgentToolClientsTest](../../../backend/services/ai-service/src/test/java/com/opencrm/ai/registry/CpqAgentToolClientsTest.java), [CpqAgentToolsTest](../../../backend/services/ai-service/src/test/java/com/opencrm/ai/registry/CpqAgentToolsTest.java) |
| language | Responses are validated against supported schemas | passed | [JsonSchemaSubsetTest](../../../backend/services/ai-service/src/test/java/com/opencrm/ai/selection/execution/JsonSchemaSubsetTest.java) |
| regression | Flag-off and disabled dispatch behavior remain covered | passed | [AgentTaskDispatcherDisabledTest](../../../backend/services/ai-service/src/test/java/com/opencrm/ai/task/AgentTaskDispatcherDisabledTest.java), [jev-decision/JevFlagOffTest](../../../backend/libs/jev-decision/src/test/java/com/opencrm/jev/JevFlagOffTest.java) |
| aggregates | Lease and dedupe rules hold on PostgreSQL | unverified | [AgentTaskQueueIntegrationTest](../../../backend/services/ai-service/src/test/java/com/opencrm/ai/task/AgentTaskQueueIntegrationTest.java) |
| events | No registered service-owned events or domain Kafka handlers in the inventory. Agent Kafka remains held. | N/A | — |

## Dependencies

- **HTTP providers** — gateway-service
- **Declared Kafka inputs** — None recorded
- **Reactor libraries** — common, security

[Scorecard](../compliance-scorecard.md) · [Model inventory](../aggregate-catalog.json)
