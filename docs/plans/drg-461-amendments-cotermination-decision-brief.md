# DRG-461 — Amendments and co-termination (BC-07-04): residual decision brief

**Status:** Proposed

**Owner decision:** ___ (drg, time)

**Story:** [DRG-461](https://linear.app/drgamtd-workspace/issue/DRG-461) — parent DRG-288; related DRG-554, DRG-561, DRG-548, DRG-547.

**Base:** `main` at `84e4ed31704598afec155a431fb2ce5706e1ec20`.

This brief authorizes no code path, schema change, Flyway migration, Kafka topic, producer or consumer,
feature flag, S4 apply enablement, asset write, or deploy. The asset lifecycle and write holds in
`AGENT.md` (DRG-652 list, including the S4 `ASSET_LIFECYCLE_HOLD`) are untouched.

## Acceptance criteria against `main`

| AC | Verdict | Evidence |
|---|---|---|
| AC1 Amendment links old and new versions | **Met (this PR closes the read gap)** | Storage already linked both sides: `amendment_document_revisions.target_quote_id NOT NULL` per revision and `amendment_document_lines.source_accepted_line_uuid` per changed line (`V1_7__contract_documents.sql`); documents also carry `supersedes_document_id` / `superseded_by_document_id`. The amendment API view did not expose either link. This PR adds `RevisionView.targetQuoteId` and `LineView.sourceAcceptedLineUuid` (fields already named in `docs/renewals-amendments/prereq/DRAFT-openapi-amendments.yaml`, `AmendmentRevision` and line schemas). Test: `AmendmentDocumentWorkflowIntegrationTest#drg461_viewLinksEachRevisionToItsQuoteVersionAndEachLineToTheAcceptedLineItChanges`. |
| AC2 CoTermDate aligns end dates and prorates via BC-03 | **Blocked: owner decision (DRG-554 OQ-554-\*) + S4 apply hold** | `amendment_documents.co_term_date` exists and is part of the commercial digest (`CommercialEnvelope.coTermDate`), but nothing sets or applies it. Aligning subscription end dates is an apply-time write to subscriptions / installed base, which sits behind the S4 hold. The co-term policy (mode, anchor, rate policy, storage shape) is the open fork set in `docs/renewals-amendments/prereq/story-drg-554-cotermination-decision-brief.md` (OQ-554-1..12), which states that product / schema / flag work for co-term is NO-GO until those forks close and names DRG-461 as the capability home only. Proration formula itself is settled (Accepted day-stub, `adr-amendment-proration-formula.md`, `QuoteContinuationPolicy.plan`), so no BC-03 work is needed once the anchor is chosen. |
| AC3 ContractAmended event emitted and assessed by BC-11 | **Blocked: event broker decision (DRG-300, Proposed) + BC-11 out of scope** | Amendment lifecycle events are `RESERVED` with no topic and no producer (`AmendmentLifecycleEventCatalog`); there is no `ContractAmended` type. Topic naming / envelope is the open DRG-300 brief (`docs/plans/drg-300-event-broker-topic-envelope-decision-brief.md`, G07). BC-11 is revenue recognition, which has no service on `main` and is out of scope in current REQs (e.g. `docs/backlog/REQ-price-ramping.md`). The DRG-554 brief also says no `ContractAmended` event is to be invented there. |

## Owner forks

| ID | Question | Recommended | Alternative |
|---|---|---|---|
| OQ-461-1 | Close AC2 by deferring to DRG-554? | Re-home AC2 to DRG-554 and leave DRG-461 AC2 as "follows DRG-554 OQ closure + S4 lift". | Keep AC2 here and implement after OQ-554-\* close. |
| OQ-461-2 | Event name for AC3 | Map `ContractAmended` to the reserved `AmendmentApplied` (document status APPLIED), so the bus has one fact, not two. | Add a separate `ContractAmended` contract-level event. |
| OQ-461-3 | BC-11 consumer | Drop "assessed by BC-11" from DRG-461; file it against the revenue-recognition epic when one exists. | Keep it and wait for BC-11. |
| OQ-461-4 | Publication of amendment events | Wait for DRG-300 acceptance (G07), then move the reserved entries to `PUBLISHED` in one story. | Publish now under the current ADR-018 naming. |

## Gates

- G07: acceptance of this brief and of DRG-300.
- G03: any flag that enables co-term apply or event publication.
- S4 asset-lifecycle hold and DRG-652 holds: unchanged; lifting them is outside this story.
