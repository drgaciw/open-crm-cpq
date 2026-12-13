# Recovery and financial consistency

**The order step can recover a lost reply in the tested scenarios. The full quote-to-revenue workflow remains incomplete.** The saga defaults to disabled. Its command port publishes submit and cancel commands. Contract creation and voiding, billing schedule creation and obligation identification currently log a deferred command. The engine records `DISPATCHED` before invoking that port, so a step log alone cannot prove that a broker or a downstream service received a command.

The design uses local transactions and at-least-once delivery. [ADR-018](../adr/ADR-018-event-delivery-guarantees-idempotency.md) describes the outbox and consumer inbox. [ADR-025](../adr/ADR-025-saga-process-manager.md), [ADR-026](../adr/ADR-026-command-messages.md) and [ADR-027](../adr/ADR-027-compensation-and-point-of-no-return.md) define orchestration, command correlation and compensation.

## Evidence from the focused run

The nine test classes below passed 165 cases on Java 25, comprising 23 common, 32 order and 110 pricing cases. Four cases exercise the new recovery scenarios. The unit profile excludes Docker tests.

| Failure or boundary | Observed result | Evidence |
|---|---|---|
| Kafka acknowledges a send, then saving the lease fails | The transaction template requests rollback. A fresh lease of the original pending row produces the same topic, key, JSON and event UUID. The inbox derives the same key at two offsets. The test models the reloaded row and broker acknowledgement. | [OutboxAcknowledgementRecoveryTest](../../backend/libs/common/src/test/java/com/opencrm/common/event/OutboxAcknowledgementRecoveryTest.java) |
| Broker or listener failure | Timeout, mixed success, retry exhaustion and bounded drain are covered. Consumer tests exercise the required transaction, claim result, dead-letter handling and delivery-coordinate fallback for records missing an event ID. The fallback only identifies a replay at the same offset. | OutboxRelayPublisherTest, KafkaConsumerSupportTest |
| Order applied, success reply delayed past the deadline | A new command UUID and attempt recover the existing order. The old reply cannot advance the new attempt. Redelivering the command and its successful reply leaves one order insert, one line insert and one transition to billing. | [OrderSagaWireRecoveryTest](../../backend/services/order-service/src/test/java/com/opencrm/order/saga/OrderSagaWireRecoveryTest.java) |
| Order applied, retries exhausted | The cancellation targets the applied order, requests cancellation of pending lines and records a fence against late submission. A delayed forward success during compensation and duplicate acknowledgements leave the saga compensated. | OrderSagaWireRecoveryTest |
| Cancellation arrives first, or a step fails around the pivot | Handler tests cover cancellation fences, tenant collisions and repairs after missing lines. Engine tests cover timed retries, held replies, reverse compensation and parking at or after the pivot or after failed compensation. Listener and sweeper activation is gated. | OrderCommandHandlersUnitTest, QuoteToRevenueSagaEngineTest, SagaFeatureFlagGatingTest |
| Monetary value through retries and pricing replay | The order fixture carries a USD 22,222.37 extended amount distinct from the USD 200 unit price. It checks the inserted line, retry command and reply. Pricing tests separately check line reconciliation, trace capture, differing rules, decimal scale and non-replayable inputs. | OrderSagaWireRecoveryTest, PriceLinesTransactionTest, CalculationReplayServiceTest |

The order tests above drive production JSON serialization, listeners, command handlers and the deadline sweeper directly. They use in-memory saga state, a set of claimed keys and mocked order and outbox repositories. The pricing and order fixtures are independent. See [financial and lifecycle checks](../contracts/integrity.md) for the quote acceptance, currency and pricing policies.

Run from `backend/` with the Maven wrapper.

```sh
./mvnw -B -T 3 -pl services/order-service,services/pricing-service -am -Punit-tests \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=OrderSagaWireRecoveryTest,OutboxAcknowledgementRecoveryTest,KafkaConsumerSupportTest,OutboxRelayPublisherTest,OrderCommandHandlersUnitTest,QuoteToRevenueSagaEngineTest,PriceLinesTransactionTest,CalculationReplayServiceTest,SagaFeatureFlagGatingTest package
```

## PostgreSQL and Kafka checks

A scratch run on native PostgreSQL 18.7 passed all 26 cases across SubmitOrderIntegrationTest (8), Q2rSagaFaultInjectionIntegrationTest (16) and SagaObservabilityIntegrationTest (2). Only the Testcontainers setup and datasource lifecycle were replaced in the scratch copy. Each database ran all eight order migrations. The Docker path and real Kafka remain unverified.

The added [SubmitOrderIntegrationTest](../../backend/services/order-service/src/test/java/com/opencrm/order/SubmitOrderIntegrationTest.java) case `rollbackAfterReplyFlushReleasesClaimAndReplayCommitsOneOrder` passed. It flushes the reply, checks the inbox claim, order, line and outbox row inside the transaction, forces rollback, checks all four counts return to zero, then retries the same command twice. Each committed count was one and the persisted line total equaled the command total.

Other existing integration cases include concurrent leases and blocked aggregates in `OutboxRelayLeasingIntegrationTest`, a broker send in `OutboxRelayKafkaIntegrationTest`, document dead letters in `QuoteAcceptedKafkaIntegrationTest`, subscription redelivery in `QuoteAcceptedSubscriptionKafkaIntegrationTest` and CRM rollback in `CrmOutboxTransactionalityTest`. `Q2rSagaFaultInjectionIntegrationTest` uses PostgreSQL with a test command port for restart, locking and timeout scenarios.

To exercise the order-specific database checks on a Docker-capable host, run from `backend/`.

```sh
./mvnw -B -pl services/order-service -am -Pintegration-tests \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=SubmitOrderIntegrationTest,Q2rSagaFaultInjectionIntegrationTest,SagaObservabilityIntegrationTest test
```

## Reply correlation correction

A wrong command UUID advanced the active saga in a regression test. An early attempt-two reply also took the inbox key for a later legitimate reply. The engine now verifies tenant, saga, direction, step, attempt and command UUID against a persisted DISPATCHED entry before buffering or claiming. The new wire tests verify that the correct reply still advances the saga once. The observability fixtures use the issued command IDs.

## Remaining risks

1. **Incomplete dispatch.** Before enabling the saga, reconcile the [command port](../../backend/services/order-service/src/main/java/com/opencrm/order/saga/port/OutboxSagaCommandPort.java) with the required downstream contracts and exercise a real success and compensation path. The unit test stops when the engine advances to the billing step. No billing side effect was verified.
2. **Crash and redelivery.** The relay observer fires before the database write commits. A published metric can count a send whose row is retried. A real broker and database test should interrupt a relay after acknowledgement, restart it, and verify the consumer effect and its inbox claim commit once across offsets.
3. **Financial reconciliation.** [Order submission](../../backend/services/order-service/src/main/java/com/opencrm/order/service/SubmitOrderCommandHandler.java) accepts the supplied total and line amounts independently. The mapper uses net price when extended amount is absent. Verify the business treatment of missing extensions, discounts, taxes, FX, fractional currency precision and cancellation credits against persisted order, billing and recognition records before claiming ledger reconciliation.
