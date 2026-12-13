# gateway-service

Route and relay identity at the edge. No commercial domain ownership.

Candidate roots and process managers include **None**.

## Validation evidence

| Dimension | Rule | Status | Evidence |
|---|---|---|---|
| boundaries | Only declared gateway routes and aliases are exposed in the tested flows | passed | [CpqGatewayRoutesTest](../../../backend/services/gateway-service/src/test/java/com/opencrm/gateway/routes/CpqGatewayRoutesTest.java), [ApprovalSubmitRouteTest](../../../backend/services/gateway-service/src/test/java/com/opencrm/gateway/routes/ApprovalSubmitRouteTest.java) |
| direction | Configuration and approval requests route to the owning services | passed | [ConfigurationValidateRoutePredicateTest](../../../backend/services/gateway-service/src/test/java/com/opencrm/gateway/routes/ConfigurationValidateRoutePredicateTest.java), [ApprovalSubmitDispatchTest](../../../backend/services/gateway-service/src/test/java/com/opencrm/gateway/routes/ApprovalSubmitDispatchTest.java) |
| regression | Identity relay and dispatch have regression coverage | passed | [IdentityRelayRoutingTest](../../../backend/services/gateway-service/src/test/java/com/opencrm/gateway/security/IdentityRelayRoutingTest.java), [GatewayDispatchSmokeTest](../../../backend/services/gateway-service/src/test/java/com/opencrm/gateway/routes/GatewayDispatchSmokeTest.java) |
| aggregates | Edge component without a business aggregate or published domain language. | N/A | — |
| invariants | Edge component without a business aggregate or published domain language. | N/A | — |
| events | Edge component without a business aggregate or published domain language. | N/A | — |
| language | Edge component without a business aggregate or published domain language. | N/A | — |

## Dependencies

- **HTTP providers** — None recorded
- **Declared Kafka inputs** — None recorded
- **Reactor libraries** — common, security

[Scorecard](../compliance-scorecard.md) · [Model inventory](../aggregate-catalog.json)
