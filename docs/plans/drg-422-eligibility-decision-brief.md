# DRG-422 (BC-01-05): eligibility rules by account, segment and region

**Status:** Proposed. Docs only. This file authorizes no code, migration, event, topic, route, service edge, flag or
hold lift. Every fork below is open until the owner fills its slot.

**Base:** `main` at `73035993`. **Date:** 2026-12-05. Claims marked with `file:line` were read in that tree. Nothing
was executed.

## Ask and acceptance criteria

DefineEligibilityRule, CheckEligibility(account, product, date) and ListSellableProducts(context), so that sellers
only see products they may sell to that customer.

| AC | Text | Verdict on `main` | Why |
| --- | --- | --- | --- |
| AC1 | Rules evaluate segment, territory, contract status and date | Not met. Blocked | No rule model in product-service. Segment and territory have no available source (B1). Contract status has no read for this use (B3). Evaluation home is constrained (B2) |
| AC2 | ListSellableProducts(context) applies eligibility | Not met. Depends on AC1 | The nearest read returns every product in the latest published version (`CatalogController.java:55-59`) |
| AC3 | EligibilityRuleDefined event is emitted | Not met. Depends on F1, F5, F6 | No such contract in `EventContractRegistry`. A published payload is pinned, so rule shape comes first |

## What exists today

- product-service has no eligibility, segment, territory or region model. Published catalog reads exist
  (`CatalogPublishService.java:128`, DRG-421).
- crm-service has an eligibility **port** for advisory recommendations. `PermissiveEligibilityGate.java:18` rejects
  nothing unless a `CatalogEligibilityClient` bean exists, and none is registered
  (`CatalogEligibilityClient.java:7`). It is a future consumer, not an implementation.
- crm-service assigns territory and segment (DRG-483) and publishes `TerritoryAssigned`
  (`EventContractRegistry.java:267-269`).
- pricing-service holds a second, unrelated `segment` and `region` on its own `customers` table
  (`Customer.java:36-42`), with fixed enums `CustomerSegment` and `CustomerRegion` (`NA`, `EMEA`, `APAC`, `LATAM`).
- approval-routing's `CommercialPolicy` stores `segment` and `region` scope as free strings
  (`CommercialPolicy.java:71-81`, DRG-441, PR #963).
- The DRG-576 brief separates this story from the lifecycle flags: "Not the four lifecycle flags"
  (`story-drg-576-catalog-eligibility-decision-brief.md:27`).

## Blockers

### B1. The only permitted segment source is held

[`docs/api/get-segment.md`](../api/get-segment.md) line 3 says DRG-422 must use only
`GET /api/v1/organizations/{id}/segment` and must not read crm-service entities or tables. That route returns
HTTP 503 `TERRITORY_ASSIGNMENT_NOT_READY` (line 29). `TerritoryAssignmentReadiness.java:11-12` returns `false` with
no runtime switch. Release preconditions are listed in
[`territory-assignment-hold.md`](../runbooks/territory-assignment-hold.md).

Two workarounds are possible and neither is taken here. A caller-supplied segment can be chosen by the caller, so it
filters a view but does not restrict what a seller may see. Reading pricing-service `customers` would create a second
segment source against the published contract.

### B2. ADR-012 limits where a new evaluator may live

[ADR-012](../adr/ADR-012-rules-engine-port-abstraction.md) is Accepted. Line 23: "New rule types extend the shared
core/port — no service embeds its own evaluator." Option D, a hand-rolled evaluator per service, was rejected
(line 38). Line 25 gives DRL authoring and execution to pricing-service. Line 26 gives configuration constraint
evaluation to configuration-engine and rule persistence to product-service.

So "eligibility belongs in product-service" holds for the BC-01 data and API, but not automatically for the matching
logic. crm-service does have a hand-written matcher (`TerritoryAssignmentRules.java`), merged after ADR-012. This brief
does not treat that as a ruling.

### B3. Contract status needs a new service edge or a projection

Contract header status is `ACTIVE`, `EXPIRED` or `TERMINATED` (`ContractStatus.java:4-8`), keyed by
`customer_account_id` (`ContractHeader.java:36-37`). It is owned by contract-asset-management. No HTTP read returns
contract headers by account, and product-service has no outbound HTTP client.

[ADR-017](../adr/ADR-017-synchronous-inter-service-communication.md) is Accepted. Its call graph is an allow-list
(D-01, lines 41-43). It has no edge from product-service to crm-service or contract-asset-management. Adding one needs
an amendment to that table with path, auth, timeouts and retry class.

## Owner decisions

Every row is `Status: Proposed`. Recommendations are proposals only.

| ID | Fork | Recommended (Proposed) | Alternatives | Owner decision |
| --- | --- | --- | --- | --- |
| F1 | Where eligibility is evaluated | Definitions, persistence and API in product-service. A pure matcher in the shared `libs/rules-engine`, which satisfies ADR-012 line 23. Cost: that library declares Drools and OpenL dependencies, which product-service would inherit unless excluded or split | (b) Plain matcher inside product-service, with an ADR-012 amendment or ruling that declarative criteria matching is not an evaluator. (c) Drools DRL in pricing-service. (d) configuration-engine core | `___ (drg, time)` |
| F2 | Segment and territory source | Release the territory hold through its runbook first, then call GetSegment from product-service under an ADR-017 amendment. Note the tension: D-02 puts new edges on `/internal/v1`, while `get-segment.md` names the `/api/v1` path | (b) Projection from `TerritoryAssigned`: contradicts "use only this endpoint", and nothing is emitted while the hold stands. (c) Caller-supplied facts, labelled advisory. (d) pricing-service `customers` | `___ (drg, time)` |
| F3 | Contract status source and meaning | A tenant-scoped contract-asset-management read by account UUID under an ADR-017 amendment. An account passes a status criterion if any of its headers covering the check date has that status | (b) Projection under ADR-018. `ContractExecuted` is only reserved (`EventContractRegistry.java:210`). (c) Drop contract status from the first slice, which changes AC1. Subscription status instead of header status | `___ (drg, time)` |
| F4 | Meaning of `account` | Account UUID. GetSegment is keyed by CRM row id and returns the UUID (`TerritoryAssignmentController.java:61`), so F2 also needs a way to resolve a UUID | CRM row id, with a mapping to the contract UUID | `___ (drg, time)` |
| F5 | Rule semantics | Allow rules per product. A product with no rule stays sellable. A product with rules is sellable only if one rule matches on every criterion it names. A missing required fact means not sellable. Validity dates are inclusive. "Region" in the title means the GetSegment territory code | Deny rules, or deny precedence. Default deny for products with no rule. Targets by product family or category. A separate region field | `___ (drg, time)` |
| F6 | Event | New `EligibilityRuleDefined` v1, owner product-service, topic `cpq.product.eligibility-rule.defined`, appended to the registry. DRG-576 A12 "No new catalog event" (line 75) covers lifecycle eligibility; confirm it does not cover this story | Reuse `PRODUCT_UPDATED`, which does not meet AC3 | `___ (drg, time)` |
| F7 | ListSellableProducts surface and enforcement | New read under `/api/v1/catalog` over the latest published version. Existing catalog and product reads stay unfiltered, so this is not enforcement; enforcement at quote line entry is a separate story | Filter existing reads. Enforce in quote-service in this story | `___ (drg, time)` |
| F8 | Tenant scope | Same interim `tid` as the catalog (`ProductTenantResolver`), with cross-tenant negative tests on every new endpoint. ADR-036 stays Proposed | Wait for a verified per-customer tenant | `___ (drg, time)` |

Related, not reopened: DRG-576 A15 (line 78) keeps region, license and tier selection for BOM composition in Drools
under parked DRG-590. If F1 or F5 would decide that selection, it needs its own owner words.

## Slices after decisions

| Slice | Content | Needs |
| --- | --- | --- |
| S1 | Rule model, DefineEligibilityRule (Admin only), `EligibilityRuleDefined` | F1, F5, F6, F8 |
| S2 | Matcher over explicit facts, with unit tests | F1, F5 |
| S3 | Account fact resolution and CheckEligibility(account, product, date) | F2, F3, F4, territory hold released, ADR-017 amendment accepted |
| S4 | ListSellableProducts | S2, S3, F7 |

Migration note: product-service tops out at `V1_10` on this base, and open PR #1241 claims `V1_11`. Take the next free
version when S1 opens its PR.

## Gates

- G07: an ADR-017 amendment (F2, F3) and any ADR-012 amendment (F1 option b) need owner acceptance.
- Territory hold: release follows its runbook. This brief does not request or perform it.
