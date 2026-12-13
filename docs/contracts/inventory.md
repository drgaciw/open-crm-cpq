# Angular API inventory and compatibility matrix

From `frontend/`, run `node scripts/contracts/inventory.mjs` to check the snapshot. Use `--write` after updating Java and TypeScript contracts, and review the diff in [inventory.json](inventory.json). Run `node --test scripts/contracts/inventory.test.mjs` to exercise discovery, gateway dispatch and incompatible fixtures. A missing route, missing operation, incompatible method or High finding fails even when writing.

## Scope

The scanner uses the TypeScript compiler to follow Angular HttpClient calls across production apps and libraries, including private list and search helpers. It records each caller variant, the method, URL template, variable type and encoding, possible query keys, request and response types, gateway owner and Spring operation. Join `service`, `controller` and the lowercased method to [the provider documents](../../backend/contracts/) for the full parameters, bodies, validation constraints and serialized field types. A query-specific `handler` takes precedence over the method when present.

The initial baseline has 173 caller variants for 164 distinct provider operations. All 164 have a controller owner. Of those, 150 resolve through the gateway including two intentional 404s. The other 14 have direct controller mappings but no gateway route. No route or feature flag is enabled by this check. The table counts distinct method and controller path pairs.

| Owner | Operations | Gateway exceptions and consumer behavior |
|---|---:|---|
| quote-service | 34 | One lifecycle change command disabled under DRG-974. Approvals go through the quote BFF. Ramp expansion projects schedule steps, preserving the legacy array response. Document download consumes a Blob. |
| pricing-service | 23 | Simulator single and bulk results, audit, pricing customers, rules and rule sets. Product types stay separate from catalog values. |
| approval-routing | 3 | Decision inbox only. Direct submission stays blocked by gateway order under DRG-980. |
| pricebook-service | 10 | Book and entry CRUD. Effective dates, publication metadata and cost references in the schema confer no permission to edit them. |
| crm-service | 37 | Opportunities, leads, contacts and organizations. The dashboard reuses CRM reads. Parent updates and hierarchy lookups return 404 pending authorization and events. |
| product-service | 35 | Catalog, product attributes, option groups, bundles and configuration rules. Product search sends type, category and status to the tenant-scoped search query. |
| contract-asset-management | 17 | Nine DRG-537 amendment operations are CAM-direct. Subscription and asset clients use their existing routes. The as-of asset query has separate dispatch. |
| order-service | 4 | Saga observability requires DRG-507 enablement and has no route in the checked profiles. |
| gateway-service | 1 | CSRF bootstrap bypasses the interceptor chain. The gateway supplies the cookie on the 204 response. |

Six abstract `BaseCrudService` methods have no concrete production subclass. They appear in `templates` separately. The scanner stops if a subclass or a fetch call needs support. Sign-out is a form POST to `/logout` and login follows the gateway's same-origin hint after a 401. These browser navigations sit outside the JSON endpoint count. UAT clients, test doubles, and backend-to-backend calls are also excluded. Activities, document generation, authorization, and configuration-engine operations can appear in provider snapshots without a direct Angular caller.

## Interpreting findings

The JSON lists consumed schema references and enum locations by service. A model is one named object schema reached while comparing a request or unwrapped response, including nested collections and page DTOs. An enum location is one service-qualified property or operation query parameter. Inline repetitions count at their own consumer boundary. An optional unused subtree contributes a projection at its root. The counts describe static coverage, independent of live test results.

The interceptor extracts `ApiResponse.data` and rebuilds a Spring page from an array plus pagination. Existing page objects pass through. The approval adapter merges routing and local field names and checks tiers and statuses. Saga, amendment and decision clients can also unwrap an envelope themselves. Their optional aliases remain visible for review.

| Priority | Finding | Action |
|---|---|---|
| High | Wrong type, unknown method or path, unsupported request field, missing required request field, rejected enum or missing required response property | Correct the producer or consumer before regeneration. Request enum subsets are allowed. Responses must fit the consumer. |
| Medium | `nullable`, `untyped` | Inspect the serialized data and the client fallback. Jackson can emit explicit null for reference fields even where the domain normally supplies a value. A TypeScript optional property alone does not accept explicit null. Verify these records before relying on a stronger invariant. |
| Low | `openEnum`, `optionalAlias` | Review string-tolerant presentation values and optional fields accepted for compatibility. The generated service contracts still contain the provider enums. |
| Intentional | `projection` | The client uses a subset. Review any new omissions before accepting the inventory. Common exclusions include Spring sort metadata, server-derived approval fields, and fields on held flows. |
| Intentional | CAM `LineCommand` quantity strings | The draft form preserves decimal text. `AmendmentQuantityContractTest` verifies Jackson accepts exact quantities beyond JavaScript's safe integer range and rejects malformed input. |

The initial comparison found an incorrect array-only wire declaration for ramp expansion and an ignored product type filter on text search. Regression coverage lives in `quote.service.spec.ts`, `ProductSearchFiltersTest` and `ProductSearchListTenantScopeIntegrationTest`. The regular product list retains its existing one-filter precedence.

This check recognizes the gateway's configured Path and Method predicates, ordered denials and RewritePath filters. It examines possible query keys per calling method, including optional branches. Dynamic runtime values, active deployment overrides, role enforcement and the presence of every optional value require HTTP and browser tests. A successful inventory check includes the reviewed snapshot of remaining differences.
