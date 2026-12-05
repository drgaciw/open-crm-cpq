# DRG-459 — Redline negotiation (BC-07-02) — Decision brief

**Status:** Proposed
**Story:** DRG-459 ([BC-07-02]): "ProposeRedline/AcceptRedline on clauses". **Parent:** DRG-288 (EPIC BC-07).
**Related:** DRG-455 (clause library, on `main`), DRG-457 (e-signature adapter, on `main`), DRG-454 (templates),
DRG-456 (rendering), DRG-461 (amendments), DRG-306 (tenancy), DRG-313 (retention).
**Owner decision:** ____ (words) at ____ (time)
**Base:** `main` at `73035993`. No code, migration, route, topic or registry change in this brief.

> Filed by a Claude Code session at drg's request. This is not an owner decision or approval. The status stays
> **Proposed** until drg decides. Every recommendation below is `Status: Proposed`.

---

## 1. Why this is a brief, not code

No accepted decision gives redlines a home service.

- [ADR-035](../renewals-amendments/adr-035-amendment-document-placement.md) (Accepted) puts the amendment document
  and a thin Contract header in contract-asset-management (CAM). Its D-04 (`:47-52`) keeps that module in CAM only
  **until** a named trigger fires. Trigger 2 is "Full CLM scope (clauses, **redlining**, non-sales contract types)".
  Its acceptance authorizes the S1 and S2 slices only (`:3`).
- The [mid-term amendment policy spec](../renewals-amendments/mid-term-amendment-policy-spec.md) (`:24`) lists
  "Clause authoring, redlining and full CLM" as out of scope.
- Clause text and its immutable snapshots live in `document-generation` (DRG-455). No ADR assigns clause
  negotiation, or any BC-07 aggregate other than ADR-035's, to that service.
- [ADR-024](../adr/ADR-024-order-orchestration-context.md) defines the order context. It does not place BC-07.

So choosing a home here would either extend CAM against D-04, create the extracted service D-04 describes, or give a
BC-07 aggregate to a BC-06 service. Each is an ADR decision (gate G07). Building one is also a product choice (G02
applies to any later deploy).

## 2. AC verdicts on `main`

A case-insensitive search for `redline` over `backend/services/*/src/main`, `frontend/libs` and `frontend/apps` finds
no redline code (only unrelated substrings such as `configuredLine`).

| AC | Verdict | Nearest thing on `main` (not a redline) |
|---|---|---|
| AC1 Each redline is versioned with author and timestamp | **Not met** | Library clause revisions: `V1_5__create_clause_library.sql:18-39` (`version_number`, `created_by`). Document-level amendment revisions: `V1_7__contract_documents.sql:155-178` |
| AC2 Accepted redlines flow into the final rendition | **Not met** | Rendition snapshot of selected clause text: `RenditionSelectedClause.java:8-11`, `DocumentRenditionService.java:26-37`. Generation itself is simulated: `DocumentGenerationService.java:81-91` |
| AC3 Rejected redlines are retained for audit | **Not met** | Append-only amendment event log table `amendment_document_events` (`V1_7__contract_documents.sql:305`); it records no redlines |

## 3. Facts that constrain the choice

| Fact | Evidence | Consequence |
|---|---|---|
| Clause revisions and rendition snapshots are tenant-scoped and their text is immutable | `ClauseVersion.java`, `RenditionSelectedClause.java`, `ClauseTenant.java:11-16` | A redline can point at an exact base text without copying the library |
| `document-generation` stores `tenant_id` as a string; CAM `contracts` stores a uuid | `V1_5__create_clause_library.sql`; `V1_7__contract_documents.sql:19` | A cross-service link needs an agreed tenant format (DRG-306, DRG-632 interim `tid`) |
| Only the clause library and renditions carry a tenant in `document-generation` | [DRG-306 brief](drg-306-tenant-provisioning-decision-brief.md) §2 | Tenant scoping of the whole generation-job surface must be settled before negotiated text flows through it |
| Signature envelopes reference a subject by `aggregate_type` / `aggregate_id` | `V1_22__create_signature_envelopes.sql:17-18` | Freezing redlines once a document is out for signature crosses services if redlines are not in CAM |
| CAM refuses ordinary versioned edits while `OUT_FOR_SIGNATURE` | `AmendmentStateMachine.java:119` | Redlines need the same freeze rule |
| ADR-035 D-03 (`:45`) says document render is requested from quote-service | ADR-035 | "Final rendition" in AC2 needs a named renderer |
| One database, one schema per service | [ADR-008](../adr/ADR-008-postgres-schema-per-service.md) | No cross-schema join or foreign key between clause text and contract rows |

## 4. OQ-459-1 — Home service

| Option | What the owner would be choosing | For | Against |
|---|---|---|---|
| **A. `document-generation` owns clause redlines (Recommended, Proposed)** | A `ClauseRedline` aggregate beside the clause library. Amend ADR-035 D-04 to say this does not by itself extract the CAM module | Base text, snapshots and tenant column are already there. No new deployable. No CAM change, so no contact with the S4 apply path or the asset holds | A BC-07 story lands in a BC-06 service. Signature state is in CAM, so the freeze rule needs a contract between the two |
| B. CAM contract-documents module | Redlines beside `amendment_documents` | Same transaction as document status and the event log | D-04 names redlining as the reason to leave CAM. Clause text is in another schema. The `documents` package also holds the S4 apply path |
| C. New contract-document service (the D-04 extraction) | Fire trigger 2 now | Follows D-04 literally and matches the CLM pillar | New deployable, schema, gateway route and Compose entry, plus moving the amendment module. Far larger than this 5-point story |
| D. quote-service | Redlines on quote documents | Render is requested there (D-03) | ADR-035 option B rejected quote-service for executed legal evidence |

`Owner decision (OQ-459-1): ___ (drg, time)`

## 5. Other forks

| ID | Question | Recommended (Proposed) | Alternatives | Owner decision |
|---|---|---|---|---|
| OQ-459-2 | What is negotiated? | One selected clause in one rendition (rendition id + selected clause row). The rendition is tenant-scoped and holds the exact base text | A CAM contract id; an amendment document revision; a quote id | ___ (drg, time) |
| OQ-459-3 | Version model | Append-only. Each proposal is a new numbered version per (rendition, clause) with author and server timestamp. Accept or reject is a separate appended record with its own actor, time and reason. No update or delete of text | A mutable row with a status column | ___ (drg, time) |
| OQ-459-4 | Who may propose and decide? | A named legal role decides; the proposer may not accept their own redline. Authors come from the token, never the request body. No counterparty (external) access in v1 | Any authenticated user in the tenant; external portal identities | ___ (drg, time) |
| OQ-459-5 | Does acceptance change the library? | No. An accepted redline is a deal-specific override. `clause_versions` is never written | Offer to promote it to a new DRAFT clause revision | ___ (drg, time) |
| OQ-459-6 | How does it reach the final rendition? | Create a **new** rendition derived from the base one with accepted text applied, recording the redline versions used. The base rendition is never changed. Open proposals block it | Overlay at render time; edit the snapshot in place (rejected: breaks DRG-455 immutability) | ___ (drg, time) |
| OQ-459-7 | Freeze rule | No propose or accept once the rendition is sent for signature. A later change needs the envelope voided and a new rendition | Allow and re-send automatically | ___ (drg, time) |
| OQ-459-8 | Which renderer makes AC2 true? | Split AC2: this story proves the derived rendition's clause snapshot; DRG-456 proves the PDF/DOCX content | Hold the whole story until DRG-456; render in quote-service per D-03 | ___ (drg, time) |
| OQ-459-9 | Events | None in v1. The AC names commands only. Any event needs its own registry and topic GO | Register `RedlineProposed` / `RedlineAccepted` now | ___ (drg, time) |
| OQ-459-10 | Retention of rejected redlines | Keep indefinitely; no soft delete or purge path until DRG-313 sets one | A fixed retention period now | ___ (drg, time) |

## 6. Proposed slice if OQ-459-1 = A (not authorized)

1. Expand-only Flyway migration in `document-generation`. The next free version on `main` at this base is `V1_6`;
   DRG-454 or DRG-456 may take it first, so take the number at implementation time.
2. `ProposeRedline`, `AcceptRedline`, `RejectRedline` and a history read under `/api/v1/documents/**`.
3. `GenerateRendition` from a base rendition plus its accepted redlines.

| Test (write first) | AC | DoD |
|---|---|---|
| A second proposal on the same clause gets version 2, with token actor and server time | AC1 | C03 |
| Stored redline text cannot be updated or deleted (PostgreSQL IT) | AC1, AC3 | C03 |
| A derived rendition carries accepted text; the base rendition and the library are unchanged | AC2 | C03 |
| A rejected redline is absent from the derived rendition and present in history with actor and reason | AC3 | C03 |
| The proposer cannot accept their own redline | AC1 | C03 |
| Another tenant gets 404 on every new endpoint | all | C17 / P03 |

## 7. Gates and holds

- **G07:** accepting the home (OQ-459-1) needs an ADR, or an amendment to ADR-035 D-04.
- **G02:** no deploy is part of this brief.
- Asset holds and `ASSET_LIFECYCLE_HOLD` are untouched. No option here may add an apply or asset write path.
- No `EventContractRegistry`, `KafkaTopics` or `published-schemas.txt` change.
