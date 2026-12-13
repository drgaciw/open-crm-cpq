# order-service

Delivery orders and persisted quote-to-revenue process management. Dispatch is distinct from successful fulfillment.

Candidate roots and process managers include **Order, SagaInstance**.

## Validation evidence

| Dimension | Rule | Status | Evidence |
|---|---|---|---|
| boundaries | Order types stay local and no synchronous service calls are added | passed | [OrderArchitectureFitnessTest](../../../backend/services/order-service/src/test/java/com/opencrm/order/OrderArchitectureFitnessTest.java) |
| aggregates | Cancellation and submission respect order ownership and fences | passed | [OrderCommandHandlersUnitTest](../../../backend/services/order-service/src/test/java/com/opencrm/order/service/OrderCommandHandlersUnitTest.java) |
| invariants | A late response cannot advance the wrong attempt | passed | [OrderSagaWireRecoveryTest](../../../backend/services/order-service/src/test/java/com/opencrm/order/saga/OrderSagaWireRecoveryTest.java) |
| events | Recovery and compensation honor the pivot | passed | [QuoteToRevenueSagaEngineTest](../../../backend/services/order-service/src/test/java/com/opencrm/order/saga/QuoteToRevenueSagaEngineTest.java) |
| direction | Orchestration respects its command ports | passed | [SagaArchitectureFitnessTest](../../../backend/services/order-service/src/test/java/com/opencrm/order/saga/SagaArchitectureFitnessTest.java) |
| language | Accepted amounts survive order mapping and retries | passed | [OrderFinancialReplayTest](../../../backend/services/order-service/src/test/java/com/opencrm/order/saga/OrderFinancialReplayTest.java) |
| regression | Held listeners and sweepers remain gated | passed | [SagaFeatureFlagGatingTest](../../../backend/services/order-service/src/test/java/com/opencrm/order/saga/SagaFeatureFlagGatingTest.java) |
| events | Dispatch reaches contract, billing and obligation owners | open P0 | [DDD-02](../exceptions.md#ddd-02) |
| aggregates | Rollback releases the inbox claim and replay persists one order | unverified | [SubmitOrderIntegrationTest](../../../backend/services/order-service/src/test/java/com/opencrm/order/SubmitOrderIntegrationTest.java) |
| invariants | Restart, deadline and locking cases recover on PostgreSQL | unverified | [Q2rSagaFaultInjectionIntegrationTest](../../../backend/services/order-service/src/test/java/com/opencrm/order/saga/Q2rSagaFaultInjectionIntegrationTest.java) |

## Dependencies

- **HTTP providers** — None recorded
- **Declared Kafka inputs** — ORDER_CANCELLATION_REJECTED, ORDER_CANCELLED, ORDER_COMMAND_CANCEL, ORDER_COMMAND_SUBMIT, ORDER_SUBMISSION_REJECTED, ORDER_SUBMITTED, QUOTE_STATUS_ACCEPTED
- **Reactor libraries** — audit, common, security

[Scorecard](../compliance-scorecard.md) · [Model inventory](../aggregate-catalog.json)
