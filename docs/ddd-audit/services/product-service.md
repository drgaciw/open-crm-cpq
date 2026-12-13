# product-service

Catalog definitions, bundles, eligibility and retirement. Configuration evaluates the published product rules.

Candidate roots and process managers include **Product, ProductBundle, CatalogVersion, ProductFamily**.

## Validation evidence

| Dimension | Rule | Status | Evidence |
|---|---|---|---|
| boundaries | Sales permissions and retirement are enforced by Catalog | passed | [SellPermissionAndRetirementTest](../../../backend/services/product-service/src/test/java/com/opencrm/product/sellpermission/SellPermissionAndRetirementTest.java) |
| aggregates | Bundles and option groups retain constraints and frozen snapshots | passed | [ProductOptionGroupConstraintTest](../../../backend/services/product-service/src/test/java/com/opencrm/product/option/ProductOptionGroupConstraintTest.java), [FrozenBundleSnapshotTest](../../../backend/services/product-service/src/test/java/com/opencrm/product/bundlesnapshot/FrozenBundleSnapshotTest.java) |
| invariants | Revision, publication and retirement honor catalog rules | passed | [ProductDefineReviseTest](../../../backend/services/product-service/src/test/java/com/opencrm/product/catalog/ProductDefineReviseTest.java), [CatalogPublishServiceTest](../../../backend/services/product-service/src/test/java/com/opencrm/product/catalog/CatalogPublishServiceTest.java), [ProductRetireTest](../../../backend/services/product-service/src/test/java/com/opencrm/product/catalog/ProductRetireTest.java) |
| events | Lifecycle changes emit owned messages | passed | [ProductLifecycleEventTest](../../../backend/services/product-service/src/test/java/com/opencrm/product/catalog/ProductLifecycleEventTest.java), [ProductBundleLifecycleEventTest](../../../backend/services/product-service/src/test/java/com/opencrm/product/bundle/ProductBundleLifecycleEventTest.java) |
| direction | The retained product validation path agrees with the evaluator fixture | passed | [ConfigurationValidateParityFixtureTest](../../../backend/services/product-service/src/test/java/com/opencrm/product/configrule/ConfigurationValidateParityFixtureTest.java) |
| language | Attributes enforce type and money constraints | passed | [AttributeMoneyValueValidationTest](../../../backend/services/product-service/src/test/java/com/opencrm/product/attribute/AttributeMoneyValueValidationTest.java), [AttributeValueValidationTest](../../../backend/services/product-service/src/test/java/com/opencrm/product/attribute/AttributeValueValidationTest.java) |
| regression | Supplier data stays in staging until reviewed | passed | [SupplierFeedStagingServiceTest](../../../backend/services/product-service/src/test/java/com/opencrm/product/supplierfeed/SupplierFeedStagingServiceTest.java) |
| boundaries | Tenant scope applies to catalog writes and children | unverified | [ProductTenantScopeIntegrationTest](../../../backend/services/product-service/src/test/java/com/opencrm/product/catalog/ProductTenantScopeIntegrationTest.java) |

## Dependencies

- **HTTP providers** — None recorded
- **Declared Kafka inputs** — None recorded
- **Reactor libraries** — common, security

[Scorecard](../compliance-scorecard.md) · [Model inventory](../aggregate-catalog.json)
