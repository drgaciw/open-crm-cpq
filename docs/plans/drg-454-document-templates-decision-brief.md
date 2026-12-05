# DRG-454 — Document templates with versioning (BC-06-01) — Decision brief

**Status:** Proposed
**Story:** DRG-454 ([BC-06-01]). **Parent:** DRG-287 (EPIC BC-06). **Siblings:** DRG-455 (clauses, Done), DRG-456
(rendering), DRG-457 (e-signature, Done), DRG-459 (redline).
**Owner decision:** ____ (words) at ____ (time)
**Base:** `main` at `73035993`. No code changes in this brief.

> Filed by a Claude Code session at drg's request. This is not an owner decision or approval. The status stays
> **Proposed** until drg decides.

---

## 1. Why this is a brief, not code

No accepted decision gives BC-06 (document composition) a home service, and the record points three ways.

| Evidence | What it says |
|---|---|
| `docs/adr/` | No ADR names an owner for BC-06 or for document templates. |
| `docs/ARCHITECTURE.md:67,93,112` | `document-generation` runs "Kafka document job consumer + REST"; "FE quote PDFs use **quote-service** documents API". This describes what runs, not who owns BC-06. |
| DRG-455 (#980) | Clause library landed in `document-generation`. |
| DRG-457 (#991) | E-signature landed in `contract-asset-management`; its Linear comment says "not document-generation". |
| `docs/renewals-amendments/adr-035-amendment-document-placement.md:45` | Accepted ADR-035 D-03: render "is requested from quote-service"; it "does not move render ownership into CAM". |
| same file, `:101`, and `adr-035-acceptance-checklist.md:45` | "Render home: quote-service request vs document-generation type ownership" is still open ("implementation ticket"). |
| `docs/renewals-amendments/amendment-document-design-spike.md:342` | Spike recommendation: "Rendering stays in document-generation". |
| `quote-service/.../document/QuoteDocumentService.java` | The proposal PDF users can generate today is built in quote-service from `templates/quote-template.html`. |

Choosing the template owner now would settle that open question by implementation.

## 2. Acceptance criteria on `main`

A search of `backend/`, `frontend/` and `docs/` for `DefineTemplate`, `PublishTemplateVersion`,
`TemplatePublished`, `PreviewDocument` and `DocumentTemplate` returns nothing.

| AC | Verdict | Evidence |
|---|---|---|
| AC1 Templates bind only to published-language DTOs | **Not met** | There is no template aggregate. The one quote template binds JPA entities: `QuoteDocumentService.java:68-69` puts `Quote` and `QuoteLineItem` into the Thymeleaf context. |
| AC2 `TemplatePublished` is emitted | **Not met** | No contract in `EventContractRegistry`, no topic in `KafkaTopics`. |
| AC3 Preview renders a sample quote | **Not met** | No preview endpoint. `DocumentGenerationService.java:81-91` simulates generation and returns a placeholder URL. `ClauseController` `/select` previews clause selection only. |

Reusable on `main`: versioned DRAFT/APPROVED/RETIRED revisions and tenant resolution in `document-generation`
(`ClauseLibraryService`, `ClauseTenant`, `V1_5__create_clause_library.sql`), and the shared outbox.

## 3. Decisions for drg

### D-01 Which service owns templates (DefineTemplate, PublishTemplateVersion, PreviewDocument)?

| Option | For | Against |
|---|---|---|
| **A. `document-generation` (recommended)** | Next to the clause library; schema `document`; gateway already routes `/api/v1/documents/**`; matches the spike; no quote-service change. | The user-visible quote PDF stays on quote-service's own template until it is moved or retired. |
| B. `quote-service` | Owns the PDF users generate today and the quote data. | Splits templates from clauses; adds a supporting subdomain to the authoring service. |
| C. `contract-asset-management` | Hosts e-signature. | Already large; its documents package is under asset holds. Not suited to quote proposals. |
| D. New service | Clean BC-06 boundary. | New service and ADR; moves landed DRG-455 and possibly DRG-457 code. |

Recommendation: A. Under A, ADR-035 D-03 still holds: quote-service *requests* a render; `document-generation` owns
templates. Please say whether that reading is right. The same answer should bind DRG-456 and DRG-459.

### D-02 What is the "QuoteVersion snapshot" that merge fields bind to?

`libs/common` has no QuoteVersion DTO. `QuoteVersionFacts` is internal to approval-routing.

| Option | Notes |
|---|---|
| **A. New published `QuoteVersionSnapshot` record in `libs/common` (recommended)** | Holds only customer-safe fields. Additive. The sample quote for preview needs no producer. Supplying real snapshots is separate quote-service work (DRG-456 or a follow-up). |
| B. Bind to `QuotePricedEvent` | Already published. It has no customer name, product name or term dates. It carries `marginFraction`, `approvalState`, `approvalTier` and `tenantId` (`QuotePricedEvent.java:50-85`), which a proposal must never merge. `quoteVersion` is the quote's optimistic-lock version. |
| C. Bind to `QuoteAcceptedEvent` | Has names and terms, but exists only after acceptance, so it is too late for a proposal. |

With A, confirm the field list. Proposed: quote id, number, version, currency, account name, term months, start and
end dates, subtotal, total discount, total; per line product external id, product name, quantity, unit of measure,
list price, net price, extended amount. No cost, margin, approval or tenant fields.

### D-03 `TemplatePublished` v1 contract

Proposed: owner = the D-01 service; topic `cpq.document.template.published`; payload `templateId`, `templateKey`,
`versionNumber`, `tenantId`, `publishedBy`, `publishedAt`. No template body. Written to the outbox in the publish
transaction. This adds to `EventContractRegistry`, `KafkaTopics` and `published-schemas.txt` only. It enables no
relay.

### D-04 Preview boundary

Proposed: preview substitutes merge fields of one template version into the built-in sample snapshot and returns
HTML. Placeholders are an allowlist of paths (for example `{{quote.number}}`). An unknown path is rejected when the
version is saved. Template text is never evaluated as Thymeleaf, SpEL or any expression language (full SpEL is
held). Merged values are HTML-escaped. PDF and DOCX per locale stay with DRG-456; redline stays with DRG-459.

### D-05 Who is the "admin"?

The clause endpoints have no role check beyond authentication. Proposed: define, revise and publish require a named
app role through `OpenCrmSecurityCustomizer`; read and preview require authentication. drg names the role. Creating
the role in the identity provider is environment work, not part of this story.

## 4. Slice if D-01 A and D-02 A are accepted

- Tables `document_templates` and `document_template_versions`, tenant-qualified keys, next free
  `document-generation` Flyway version (`V1_6` on this base; may need renumbering at merge, and DRG-456 or DRG-459
  may want the same number).
- Versions are immutable. DRAFT to PUBLISHED once; a change is a new DRAFT version. Concurrent publish gets 409.
- `/api/v1/documents/templates`: define, add version, publish, list, get, preview.
- Tenancy: reuse `ClauseTenant` (interim Entra `tid`, DRG-632). Every endpoint gets a cross-tenant negative test.
  DRG-306 does not block this slice.
- Tests first: unknown merge field rejected (AC1); the binding type is in the published-language package and no
  entity is reachable from it (AC1); publish writes exactly one outbox row (AC2); preview of the sample quote (AC3).
- Not in scope: `quote-template.html`, rendition, redline, clause changes, any contract or asset write path, UI.

## 5. Gates

- G07: accepting D-01 (as an ADR or a recorded decision) and D-02.
- CODEOWNERS review (`@drgamtd0`) on the migration in the later code PR.
- G03: none needed. The outbox relay stays off by default.
