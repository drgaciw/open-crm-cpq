# DRG-314 — BC-18 model version aggregate: placement and contract — Decision brief

**Status:** Proposed
**Story:** DRG-314 ([BC-18-01] Model version aggregate with tagging). **Parent:** DRG-280 (EPIC BC-18).
**Siblings:** DRG-315 (BC-18-02 sandbox environments and promotion), DRG-316 (BC-18-03 rollback),
DRG-317 (BC-18-04 diff and promotion history).
**Owner decision:** ____ (words) at ____ (time)
**Base:** `main` at `976662c3`. No code changes in this brief.

> Filed by a Claude Code session at drg's request. This is not an owner decision or approval. The status stays
> **Proposed** until drg accepts it (G07).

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

The gap is real, but code can't start yet. BC-18 is a new bounded context with no home service. Every earlier
placement decision went through an ADR: ADR-035 (amendment document), ADR-037 and ADR-039 (asset), ADR-038
(account). Neither the epic (DRG-280) nor the Notion design names a service. Two other choices are also
architectural: a new published event contract, and how to read "per environment" before DRG-315 defines
environments. Picking these in a feature PR would be implementing around G07.

## 2. Forks for the owner

| Fork | Options | Recommended | Why |
| --- | --- | --- | --- |
| P1 Home of the aggregate | (a) new `model-governance` service (module, DB, gateway route, deploy); (b) interim host in an existing service, in a package that can be extracted later; (c) shared library, each artefact owner keeps its own `model_versions` table | **(b) interim host in `product-service`**, package `com.opencrm.product.modelversion`, own tables, no foreign keys into catalog tables. Extraction to (a) is a later ADR. | (a) adds a deployable and a G02 deploy step for a Phase 0 story with no consumer yet. (c) splits GetActiveVersion across four services, and DRG-317 diff/history would need a fan-out. product-service already owns the only immutable published version (CatalogVersion), and ADR-039 is a precedent for "stays here for now". Alternatives: pricing-service, which owns rule set and procedure, two of the four artefact types. |
| P2 What a ModelVersion references | copy the artefact content; reference it | **Reference**: `artefactType` (`CATALOG`, `RULE_SET`, `PRICING_PROCEDURE`, `POLICY`), `artefactKey`, the owner's local version id/number, `contentHash`, `versionTag`, `changeSet`, `createdBy`, `createdAt`. Row is insert-only. | The owners keep their content and local versions (no data migration). The hash makes the reference verifiable. |
| P3 Content hash | owner supplies; BC-18 computes | **Owner supplies** `sha256:<hex>` over canonical JSON of the artefact, same label format as DRG-311 D8/D9 (`delegated-drg-311-decisions-2026-12-05.md`). BC-18 checks the format and rejects a second version with the same `(artefactType, artefactKey, contentHash)` as a no-op duplicate. | Only the owner can see the content. Reusing the DRG-311 format keeps traces and model versions comparable. |
| P4 VersionTag | free text; semver; generated | **Owner-supplied label**, unique per `(artefactType, artefactKey)`, pattern `[A-Za-z0-9._-]{1,64}`; TagVersion adds more tags to an existing version (tags are labels, never moved). | Matches "TagVersion" as a separate command. Moving a "live" pointer is activation (P6), not tagging. |
| P5 ChangeSet | free text summary; structured diff | **Structured, owner-supplied**: list of `{itemId, change: ADDED\|CHANGED\|REMOVED}` plus an optional summary. An empty list is allowed only for the first version. | DRG-317 (diff) can build on it. BC-18 cannot compute a diff without the content (P2). |
| P6 "Per environment" before DRG-315 | wait for DRG-315; one fixed environment; open string key | **Open environment key, seeded with `production` only**. A new version is not live until an `ActivateVersion(environment, versionId)` call. GetActiveVersion(`artefactType`, `artefactKey`, `environment`) returns the active version or 404. Sandbox environments, promotion rules and approval stay in DRG-315. | Meets AC3 without defining promotion. The key column does not change when DRG-315 adds environments. |
| P7 Event | `ModelVersionCreated` v1 only; also `ModelVersionActivated` | **`ModelVersionCreated` v1** on `cpq.model-version.created` (the `cpq.<context>.<event>` pattern of `cpq.catalog.published` and `cpq.pricing.procedure.released`; avoids the `cpq.configuration.*` names used by configuration-engine), registered in `EventContractRegistry` as PUBLISHED and owned by the P1 host, written through the outbox (ADR-018). Activation event is deferred to DRG-315. | AC2 names one event. GitNexus rated the registry CRITICAL in DRG-310, so the registry change is additive only: one constant, one entry, one topic. |
| P8 API and auth | internal only; admin API | **Internal** `POST /internal/model-versions` and `POST /internal/model-versions/{id}/tags` (`Internal.Invoke`) for artefact owners; `GET /api/v1/model-versions/active?...` readable by any authenticated caller; activation is `Admin` only (ADR-016). | Creation comes from the owners' release/publish paths, not from people. Reads let downstream calculations cite the version (story goal). |
| P9 Wiring owners | in DRG-314; follow-ups | **Follow-ups**: DRG-314 lands the aggregate, API and event only. Calls from catalog publish, rule set, procedure release and policy define go in one story each. | Keeps the story to its ACs and to one service's tests. |

## 3. What DRG-314 would deliver once P1–P9 are decided

- One Flyway migration in the P1 host: `model_versions`, `model_version_tags`, `model_version_activations`.
  Insert-only for versions and tags (a database trigger or a check that rejects updates of `content_hash`).
- `ModelVersion` aggregate with `create`, `tag` and `activate`, plus `GetActiveVersion`.
- `ModelVersionCreated` v1 contract and outbox publish, pinned by `EventContractRegistryTest`.
- Tests: unit tests for aggregate invariants (immutable hash, unique tag, duplicate hash), a slice test for the
  API and auth, and one Testcontainers IT for the migration, outbox row and active lookup.

## 4. Open for the owner

1. P1: interim home (`product-service` recommended, `pricing-service` the alternative) or a new service with an ADR.
2. P6: is "seeded `production` plus explicit activation" an acceptable reading of AC3 before DRG-315?
3. P7: topic name and whether activation also emits an event now.
4. Should this be recorded as a new ADR (BC-18 placement) instead of being accepted in this brief?

## 5. Not verified

- The GitNexus index is stale. The "no implementation" finding comes from a text search of `backend/` on `976662c3`.
- The topic name was checked only against the `cpq.` prefix rule in `KafkaTopicsTest.java:27` and the existing names in `KafkaTopics.java`.
