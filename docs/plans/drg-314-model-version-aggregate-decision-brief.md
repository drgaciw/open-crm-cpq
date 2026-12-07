# DRG-314 — BC-18 model version aggregate: placement and contract — Decision brief

**Status:** Accepted
**Story:** DRG-314 ([BC-18-01] Model version aggregate with tagging). **Parent:** DRG-280 (EPIC BC-18).
**Siblings:** DRG-315 (BC-18-02 sandbox environments and promotion), DRG-316 (BC-18-03 rollback),
DRG-317 (BC-18-04 diff and promotion history).
**Owner decision:** Accepted by Claude Code session b3 under drg's delegation ("i delegate these decision to you", 2026-12-07 ~02:20Z). drg can override.
**Base:** `main` at `976662c3`. No code changes in this brief.

> **Decisions:** P1 (b), an interim host in `product-service`. P1b (ii), event-driven ingestion. P2–P9 as recommended. Per §4.1, the decisions are to be recorded as an ADR. Linear DRG-314 comment 612567f0.

---

## 1. Why this is a brief, not code

The acceptance criteria are:

1. A ModelVersion has a VersionTag, ChangeSet and immutable content hash.
2. ModelVersionCreated event is emitted.
3. GetActiveVersion(context) returns the version currently live per environment.

None is met on `main`. A search for `ModelVersion`, `VersionTag`, `GetActiveVersion` and `BC-18` under `backend/`
finds no aggregate, table, endpoint or event. It finds only comments saying BC-18 has not landed:

- `PricingProcedure.java:22-23` and `V15__pricing_procedures.sql:7-8`: `versionNumber` "is not a promoted BC-18 revision".
- `CommercialPolicy.java:30-32` and `PolicyDefinedEvent.java:15-16`: same for `policyVersion`; also names
  `RuleSet.ruleSetVersion` and `Playbook.definitionVersion` as the same local stand-in.
- `TraceVersions.java:18`: price book and procedure have no published version "(BC-18 is not landed)".
- `CatalogVersion.java:17-18` (DRG-421, BC-01-04): catalog publish already has its own immutable version header.

The gap is real, but code can't start yet. BC-18 is a new bounded context with no home service, and neither the
epic (DRG-280) nor the Notion design names one. The closest precedent is ADR-024 (Accepted 2026-10-17, `ADR-024:3`).
It placed the order orchestration context, a new context, through its own ADR, and that ADR amends ADR-008 to add a
schema (`ADR-024:6`). ADR-035, ADR-037 and ADR-038 also decided placement by ADR. ADR-039 is only **Proposed**
(`ADR-039:3`), so it is weak precedent for "stays here for now".

Three other rules constrain the choice:

- **ADR-008** "does not authorize new schemas" (`ADR-008:6`). One service owns one schema (`ADR-008:24`), so a new
  BC-18 service needs an ADR that amends ADR-008, as ADR-024 did.
- **ADR-017 D-01** makes the synchronous call graph an allow-list (E1 to E6, `ADR-017:19-24`). "A new edge needs an
  amendment to this table, with its path, auth, timeouts and retry class" (`ADR-017:43`). New edges use
  `/internal/v1/**` with a service token (D-02).
- **AGENT.md:187** lists `EventContractRegistry`, `KafkaTopics`, `EventContractRegistryTest` and a service's Flyway
  migration sequence as shared files. Work that touches them must not be stacked. It starts its own stack off `main`
  or is serialized.

Two further choices are architectural: a new published event contract, and how to read "per environment" before
DRG-315 defines environments. Picking any of these in a feature PR would be implementing around G07.

## 2. Forks for the owner

| Fork | Options | Recommended | Why |
| --- | --- | --- | --- |
| P1 Home of the aggregate | (a) new `model-governance` service (module, new schema, gateway route, deploy); (b) interim host in an existing service, in a package that can be extracted later; (c) shared library, each artefact owner keeps its own `model_versions` table | **(b) interim host in `product-service`**, package `com.opencrm.product.modelversion`, tables in the existing `product` schema, no foreign keys into catalog tables. Extraction to (a) is a later ADR. | (a) needs an ADR that amends ADR-008 for the new schema (`ADR-008:6`, as `ADR-024:6` did), plus a G02 deploy step, for a Phase 0 story with no consumer yet. (c) splits GetActiveVersion across the three owning services (product, pricing, approval-routing), and DRG-317 diff/history would need a fan-out. product-service already owns the only immutable published version (CatalogVersion). The alternative host is pricing-service, which owns two of the four artefact types (rule set and procedure). |
| P1b How versions reach BC-18 | (i) owners **push** through `POST /internal/v1/model-versions`; (ii) BC-18 **consumes** the owners' existing events through an inbox (ADR-018 D6) | **(ii) event-driven**, with (i) as the fallback if the owner wants creation to be synchronous with release | (i) adds new synchronous edges: pricing-service → product-service and approval-routing → product-service (catalog is in-process). Each needs an **ADR-017 D-01 amendment** (rows E7 and E8 with path, service-token auth, timeouts, retry class; `ADR-017:43`). It also couples the owners' release paths to product-service availability. (ii) adds no edges and follows ADR-018, but it is not free. `cpq.catalog.published`, `cpq.pricing.procedure.released` and `cpq.approval.policy.defined` exist. `RuleSetPublished` is only **reserved** with no payload or emitter (`EventContractRegistry.java:219-220`). None of the four payloads carries a content hash or change set. So (ii) needs additive fields on three contracts and a first emitter for RuleSetPublished, which are all shared-file registry changes (AGENT.md:187). Also, versions appear only after the event is consumed, so GetActiveVersion can trail a release by the outbox polling delay. |
| P2 What a ModelVersion references | copy the artefact content; reference it | **Reference**: `artefactType` (`CATALOG`, `RULE_SET`, `PRICING_PROCEDURE`, `POLICY`), `artefactKey`, the owner's local version id/number, `contentHash`, `versionTag`, `changeSet`, `createdBy`, `createdAt`. Row is insert-only. | The owners keep their content and local versions (no data migration). The hash makes the reference verifiable. |
| P3 Content hash | owner supplies; BC-18 computes | **Owner supplies** (in the API call under P1b(i), or as an added event field under P1b(ii)) `sha256:<hex>` over canonical JSON of the artefact, same label format as DRG-311 D8/D9 (`delegated-drg-311-decisions-2026-12-05.md`). BC-18 checks the format and rejects a second version with the same `(artefactType, artefactKey, contentHash)` as a no-op duplicate. | Only the owner can see the content. Reusing the DRG-311 format keeps traces and model versions comparable. |
| P4 VersionTag | free text; semver; generated | **Owner-supplied label**, unique per `(artefactType, artefactKey)`, pattern `[A-Za-z0-9._-]{1,64}`; TagVersion adds more tags to an existing version (tags are labels, never moved). | Matches "TagVersion" as a separate command. Moving a "live" pointer is activation (P6), not tagging. |
| P5 ChangeSet | free text summary; structured diff | **Structured, owner-supplied**: list of `{itemId, change: ADDED\|CHANGED\|REMOVED}` plus an optional summary. An empty list is allowed only for the first version. | DRG-317 (diff) can build on it. BC-18 cannot compute a diff without the content (P2). |
| P6 "Per environment" before DRG-315 | wait for DRG-315; one fixed environment; open string key | **Open environment key, seeded with `production` only**. A new version is not live until an `ActivateVersion(environment, versionId)` call. GetActiveVersion(`artefactType`, `artefactKey`, `environment`) returns the active version or 404. Sandbox environments, promotion rules and approval stay in DRG-315. | Meets AC3 without defining promotion. The key column does not change when DRG-315 adds environments. |
| P7 Event | `ModelVersionCreated` v1 only; also `ModelVersionActivated` | **`ModelVersionCreated` v1** on `cpq.model-version.created` (the `cpq.<context>.<event>` pattern of `cpq.catalog.published` and `cpq.pricing.procedure.released`; avoids the `cpq.configuration.*` names used by configuration-engine), registered in `EventContractRegistry` as PUBLISHED and owned by the P1 host, written through the outbox (ADR-018). Activation event is deferred to DRG-315. | AC2 names one event. GitNexus rated the registry CRITICAL in DRG-310, so the registry change is additive only: one constant, one entry, one topic. |
| P8 API and auth | internal only; admin API | Under P1b(ii) creation has **no HTTP endpoint**: it is the event consumer. TagVersion and ActivateVersion are `Admin` only (ADR-016) on `/api/v1/model-versions/**`. `GET /api/v1/model-versions/active?...` is readable by any authenticated caller. Under P1b(i), add `POST /internal/v1/model-versions` (service token, `/internal/v1/**` per ADR-017 D-02) after the D-01 amendment is accepted. | Creation follows the owners' release/publish paths, not people. Reads let downstream calculations cite the version (the story's goal). A read by another service through HTTP would itself be a new D-01 edge, so downstream citation should read the version from the event or from its own copy until an edge is accepted. |
| P9 Wiring owners | in DRG-314; follow-ups | **Follow-ups**: DRG-314 lands the aggregate, the catalog wiring (same service, so no edge under either P1b option) and the event only. Pricing procedure, rule set and policy each go in their own story, serialized and not stacked, because each touches `EventContractRegistry` (AGENT.md:187). | Keeps the story to its ACs and to one service's tests. |

## 3. What DRG-314 would deliver once P1–P9 are decided

- One Flyway migration in the P1 host: `model_versions`, `model_version_tags`, `model_version_activations`.
  Insert-only for versions and tags (a database trigger or a check that rejects updates of `content_hash`).
- `ModelVersion` aggregate with `create`, `tag` and `activate`, plus `GetActiveVersion`.
- `ModelVersionCreated` v1 contract and outbox publish, pinned by `EventContractRegistryTest`. This touches the
  shared `EventContractRegistry` and `KafkaTopics` files, so the PR starts its own stack off `main` (AGENT.md:187).
- Tests: unit tests for aggregate invariants (immutable hash, unique tag, duplicate hash), a slice test for the
  API and auth, and one Testcontainers IT for the migration, outbox row and active lookup.

## 4. Open for the owner

1. **Record this as an ADR (recommended), not as an accepted brief.** BC-18 is a new bounded context, and ADR-024
   (Accepted) is the precedent for placing one through its own ADR. If the owner picks P1(a), that ADR must also
   amend ADR-008. If the owner picks P1b(i), it must also amend ADR-017 D-01 (E7, E8). This brief can serve as
   that ADR's draft.
2. P1: interim home (`product-service` recommended, `pricing-service` the alternative) or a new service.
3. P1b: event-driven ingestion (recommended) or owner push with the ADR-017 amendment.
4. P6: is "seeded `production` plus explicit activation" an acceptable reading of AC3 before DRG-315?
5. P7: topic name and whether activation also emits an event now.

## 5. Not verified

- The GitNexus index is stale. The "no implementation" finding comes from a text search of `backend/` on `976662c3`.
- The topic name was checked only against the `cpq.` prefix rule in `KafkaTopicsTest.java:27` and the existing names in `KafkaTopics.java`.
