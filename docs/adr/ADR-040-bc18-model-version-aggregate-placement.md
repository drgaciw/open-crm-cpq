# ADR-040: BC-18 model version aggregate, placement and contract

**Status:** Proposed
**Date:** 2026-12-07
**Deciders:** ____ (owner slot, blank)
**Owner decision:** ____ (words) at ____ (time)
**Backlog:** [DRG-314](https://linear.app/drgamtd-workspace/issue/DRG-314) (BC-18-01), parent epic DRG-280 (BC-18). Siblings DRG-315, DRG-316, DRG-317.
**Source:** [DRG-314 decision brief](../plans/drg-314-model-version-aggregate-decision-brief.md) (Accepted on `main`, PR #1316; decisions recorded in Linear DRG-314 comment 612567f0 under drg's delegation). This ADR is the record that brief section 4.1 asks for.
**Relates to:**
- [ADR-008](ADR-008-postgres-schema-per-service.md) (schema per service; authorizes no new schema)
- [ADR-016](ADR-016-identity-authentication-service-trust.md) (roles, `/internal` service tokens)
- [ADR-017](ADR-017-synchronous-inter-service-communication.md) (D-01 edge allow-list)
- [ADR-018](ADR-018-event-delivery-guarantees-idempotency.md) (outbox, inbox, envelope)
- [ADR-024](ADR-024-order-orchestration-context.md) (precedent: a new context placed by its own ADR)
- [DRG-315/316/317 brief](../plans/drg-315-317-bc18-promotion-rollback-diff-decision-brief.md) (Proposed; builds on this ADR)

**Acceptance of this ADR is G07 and belongs to the owner.** While the status is Proposed this document is
documentation only. The code that implements it is in a separate draft PR.

---

## Context

BC-18 (model governance) has no home service. DRG-314 asks for a ModelVersion with a VersionTag, a ChangeSet and an
immutable content hash, a `ModelVersionCreated` event, and `GetActiveVersion` per environment. On `main`, none of
these exists; pricing, approval and trace code say "BC-18 is not landed" (see the brief, section 1).

Constraints:

- ADR-008 does not authorize new schemas; one service owns one schema.
- ADR-017 D-01 makes the synchronous call graph an allow-list; a new edge needs an amendment.
- `EventContractRegistry`, `KafkaTopics`, `EventContractRegistryTest` and a service's Flyway sequence are shared
  files (AGENT.md:187): PRs touching them are not stacked.

## Decision

These are the decisions recorded in Linear DRG-314 comment 612567f0. They are the brief's recommendations.

### D-01 Placement (brief P1, option b)

BC-18 is hosted in `product-service`, package `com.opencrm.product.modelversion`, tables in the existing `product`
schema with no foreign keys into catalog tables. This adds no schema and no service, so ADR-008 is not amended.
Extraction to a `model-governance` service is a later ADR and needs its own G02 deploy step.

### D-02 Ingestion (brief P1b, option ii)

Versions reach BC-18 by consuming the artefact owners' existing events through an inbox (ADR-018 D6). There is no
HTTP create endpoint and no new synchronous edge, so ADR-017 D-01 is not amended. If the owner later wants creation
synchronous with release, owner push through `POST /internal/v1/model-versions` needs an ADR-017 D-01 amendment
(new rows for the pricing-service and approval-routing edges).

### D-03 Shape (brief P2 to P5)

- A ModelVersion **references** the artefact: `artefactType` (`CATALOG`, `RULE_SET`, `PRICING_PROCEDURE`,
  `POLICY`), `artefactKey`, the owner's local version id or number, `contentHash`, `versionTag`, `changeSet`,
  `createdBy`, `createdAt`. Rows are insert-only.
- `contentHash` is supplied by the owner as `sha256:<hex>` over canonical JSON (same label format as DRG-311).
  A second version with the same `(artefactType, artefactKey, contentHash)` is a no-op duplicate.
- `versionTag` is an owner-supplied label, unique per `(artefactType, artefactKey)`, pattern `[A-Za-z0-9._-]{1,64}`.
  TagVersion adds further tags to an existing version; tags are never moved.
- `changeSet` is a structured list of `{itemId, change: ADDED|CHANGED|REMOVED}` plus an optional summary. An empty
  list is allowed only for the first version of an artefact.

### D-04 Environments (brief P6)

The environment is an open string key, seeded with `production` only. A new version is not live until
`ActivateVersion(environment, versionId)`. `GetActiveVersion(artefactType, artefactKey, environment)` returns the
active version or 404. Sandbox environments, promotion rules and approval stay in DRG-315.

### D-05 Event (brief P7)

`ModelVersionCreated` v1 on topic `cpq.model-version.created`, PUBLISHED in `EventContractRegistry`, owned by
`product-service`, written through the outbox (ADR-018). An activation event is deferred to DRG-315.

### D-06 API and auth (brief P8)

TagVersion and ActivateVersion are `Admin` only on `/api/v1/model-versions/**`. `GET /api/v1/model-versions/active`
is readable by any authenticated caller, scoped to the caller's tenant. Reads by other services over HTTP would be a
new D-01 edge, so downstream citation uses the event or the consumer's own copy until an edge is accepted.

### D-07 Wiring owners (brief P9)

DRG-314 lands the aggregate, the in-process catalog wiring (same service, no edge) and the event. Pricing procedure,
rule set and policy each wire in their own serialized story, because each needs additive fields on an existing
contract and, for `RuleSetPublished`, a first emitter (shared registry files).

## Consequences

- No new schema, service, route or synchronous edge. No G02 step.
- Versions for non-catalog artefacts appear only after those owners emit a hash and change set; until each follow-up
  lands, only `CATALOG` versions exist.
- A version can trail a release by the outbox polling delay.
- The tables are shaped so DRG-315 to DRG-317 add environments, a promotion-history table and read endpoints without
  changing the DRG-314 columns.

## Open for the owner

- Accept, amend or reject D-01 to D-07 (G07).
- Whether activation should emit an event now (this ADR defers it to DRG-315).
- Who may activate: this ADR keeps `Admin` only until DRG-315 F1 decides the promotion role rule.
