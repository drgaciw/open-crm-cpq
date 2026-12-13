# Bounded contexts and translations

A deployable unit may host several contexts. A listed aggregate is a candidate consistency boundary for the audit. The [invariant catalog](invariant-catalog.json) identifies the types and tests under review. The [dependency inventory](context-dependencies.json) records the actual HTTP caller → provider direction, direct Maven libraries and unique listener topics per module. The arrows below show the direction of business facts.

```mermaid
flowchart LR
    Product[Catalog] -->|Product facts| Config[Configuration]
    Product -->|Replicated units| Pricing
    Book[Price Book] -->|Effective prices| Pricing
    Config -->|Validated selections| Quote
    Pricing -->|Line amounts and metrics| Quote
    Quote -->|Approval request| Approval
    Approval -->|Decision and digest| Quote
    Quote -->|Accepted| CRM[CRM pipeline]
    Quote -->|Accepted| Document[Document generation]
    Quote -->|Accepted| Subscription
    Quote -.->|Held orchestration| Order
    subgraph CAM [Contract and asset management]
        Contract -->|Contract line IDs| Subscription
        Amendment -->|Change intent| Asset
        Subscription -->|Subscription ID| Asset
    end
```

This diagram focuses on commercial handoffs. Solid edges include local relationships and declared consumers. A binding alone cannot establish runtime traffic. The [HTTP review](../architecture-audit/http.md) lists six pairs outside ADR-017 and possible callback cycles.

| Upstream authority | Downstream use and translation | Boundary to preserve |
|---|---|---|
| Product and Price Book | Configuration reads product rules. Pricing replicates catalog units and resolves time-specific prices. | Configuration owns selections. Pricing owns calculated results. Product owns definitions and retirement. |
| Pricing and Configuration | Quote translates priced output and validated configurations into its own line snapshot. | Acceptance preserves the commercial snapshot. A line reference does not transfer catalog ownership. |
| Approval Routing | Quote submits facts and consumes approval decisions through its facade. | [ADR-013](../adr/ADR-013-quote-bff-approvals-single-writer.md) keeps approval writes in Routing. The historical local read remains enabled. |
| Quote | CRM, Document Generation, Subscriptions and the gated Order listener consume acceptance. | A single accepted quote drives separate local transactions. The four consumers do not share an aggregate. |
| CRM | Accounts, Pipeline, Engagement, Guidance and Records have internal module rules. | Account and Opportunity stay in CRM under [ADR-038](../adr/ADR-038-account-service-extraction.md) and [ADR-041](../adr/ADR-041-opportunity-service-extraction.md). Tenant ownership remains proposed. |
| Contracts and Assets | Contracts, subscriptions, amendment documents, usage and installed assets share a host. | [ADR-037](../adr/ADR-037-asset-installed-base.md) makes Asset a separate context. Placement stays open. The provider signature adapter translates external vocabulary. |
| Order | A persisted process manager coordinates submit and cancel through command and reply contracts. | A retry has its own attempt and command ID. The same sale must not create a second order. Downstream work remains deferred. |
| Authorization and Gateway | Role assignments and permission grants come from Authorization. Gateway routes and relays identity. | Each business service applies its own resource rules. The edge owns no commercial aggregate. |
| AI | Agent tasks consume allowed tools through the gateway. CRM applies its own fact policy. | Advisory results do not replace commercial decisions. Feature holds remain in force. |

## Shared libraries

[ADR-011](../adr/ADR-011-shared-maven-libs-published-language.md) governs the published language. The domain audit requires fresh suite evidence for each library alongside the reactor dependency checks.

| Library | Allowed responsibility | Evidence examples |
|---|---|---|
| common | Stable identifiers, arithmetic, event envelopes and published contracts | AccountIdTest, DddMoneyInvariantTest, EventContractFitnessTest, PublishedSchemaCompatibilityTest |
| security | Actor and transport conventions, boundary verification | SecurityBaselineFitnessTest, ApiBoundaryTest |
| rules-engine | Rule ports and shared fact representations | HybridRuleEnginePortTest, SharedPricingFactsTest |
| audit | Append and hashing mechanics | AuditHashingTest, AuditTrailServiceTest |
| jev-decision | Advisory transport with disabled defaults | JevFlagOffTest, JevAdvisoryRunnerTest |

Business lifecycle rules belong to the owning context. A second implementation importing a shared type does not establish agreement on the meaning of a value. The [flat subscription finding](exceptions.md#ddd-06) illustrates this distinction.
