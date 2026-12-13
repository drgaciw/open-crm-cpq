# pricebook-service

Own effective prices and costs. Supply a price as of a requested date.

Candidate roots and process managers include **PriceBook, CostBook**.

## Validation evidence

| Dimension | Rule | Status | Evidence |
|---|---|---|---|
| boundaries | Internal resolution is protected by service role rules | passed | [InternalPriceBookResolveAsOfSecurityTest](../../../backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/internal/InternalPriceBookResolveAsOfSecurityTest.java), [InternalPriceBookResolveBatchSecurityTest](../../../backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/internal/InternalPriceBookResolveBatchSecurityTest.java) |
| aggregates | Entry commands respect book and version constraints | passed | [PriceBookEntryContractTest](../../../backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/PriceBookEntryContractTest.java) |
| invariants | Date boundaries govern as-of selection | passed | [PriceBookAsOfResolutionServiceTest](../../../backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/internal/PriceBookAsOfResolutionServiceTest.java) |
| events | Publication uses the local outbox wiring | unverified | [PriceBookOutboxWiringTest](../../../backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/PriceBookOutboxWiringTest.java) |
| direction | Only service clients can use batch resolution | passed | [InternalPriceBookResolveBatchSecurityTest](../../../backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/internal/InternalPriceBookResolveBatchSecurityTest.java) |
| language | Effective ranges have consistent endpoints | passed | [EffectiveDateRangeTest](../../../backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/EffectiveDateRangeTest.java) |
| regression | Price book and cost book commands have service coverage | passed | [PriceBookServiceTest](../../../backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/PriceBookServiceTest.java), [CostBookServiceTest](../../../backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/CostBookServiceTest.java) |
| aggregates | Concurrent price and cost intervals cannot overlap | unverified | [BookEntryConcurrencyIntegrationTest](../../../backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/BookEntryConcurrencyIntegrationTest.java) |
| events | Publication emits the registered version | passed | [PriceBookServiceTest](../../../backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/PriceBookServiceTest.java), [common/EventContractFitnessTest](../../../backend/libs/common/src/test/java/com/opencrm/common/event/EventContractFitnessTest.java) |
| invariants | Resolve published books when draft entries also exist | unverified | [DDD-07](../exceptions.md#ddd-07) |

## Dependencies

- **HTTP providers** — None recorded
- **Declared Kafka inputs** — None recorded
- **Reactor libraries** — common, security

[Scorecard](../compliance-scorecard.md) · [Model inventory](../aggregate-catalog.json)
