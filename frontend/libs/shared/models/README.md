# shared-models

## Service contracts

The 13 service documents in `backend/contracts/` describe controller operations,
request and response types, and envelopes. Each has a generated TypeScript module
in `src/lib/generated/`. Keep service-specific enum sets separate. Use an adapter
for UI projections and narrow fields with `Present` only when the caller requires
a populated record. The [inventory](../../../../docs/contracts/inventory.md) tracks
the consumed subset and exceptions. See the [validation report](../../../../docs/contracts/validation.md)
for generation, compatibility checks and test commands.

## Catalog and pricing contracts

The product and pricing service unit tests generate OpenAPI 3.0 component schemas
from compiled Java models and compare them with the checked-in snapshots under
each service's `src/test/resources/contracts/`. They use Swagger Core for DTO
properties and Jackson for enum and null serialization. The frontend CI stage runs
`npm run contracts:check` to verify that the generated TypeScript matches both
snapshots. Neither stage needs a live service.

This covers the catalog product response, published product, create and update
requests, each service's product type enum, and pricing waterfall steps.
The catalog UI retains its existing required fields for persisted products.
These two focused snapshots cover components only.

After an intentional Java contract change, run these commands from the repository
root with JDK 25 and the frontend dependencies installed.

```sh
(
  cd backend
  ./mvnw -Punit-tests -pl services/product-service,services/pricing-service -am test \
    -Dtest=ProductOpenApiContractTest,PricingOpenApiContractTest \
    -Dsurefire.failIfNoSpecifiedTests=false -DupdateFrontendContracts=true
) && (
  cd frontend
  npm run contracts:generate && npm run contracts:check
)
```

Review both snapshots and the generated files under `src/lib/generated/` together.
Update labels and tests for any new values. Run the Maven command without
`-DupdateFrontendContracts=true` to check the snapshots without rewriting them.

## Running unit tests

Run `nx test shared-models` to execute the unit tests.
