# DRG-959 rendition quote ownership and read scope: decision brief

Status: Proposed
Owner decision: (blank, for drg)
Issue: DRG-959 (document-generation part, findings G13 and G14; AC-5)
Gate: G07 (a read edge from document-generation to quote-service needs an ADR decision) and, if a column is added, G04 for any backfill.

Static read of `origin/main` `aa9b75b8`. Nothing was run. Not an owner decision.

## Context

- `DocumentRenditionService.generate` (`backend/services/document-generation/src/main/java/com/opencrm/document/service/DocumentRenditionService.java:26-33`) creates a job for any `quoteId` and `customerId` in the request body (`GenerateRenditionRequest`). The only server-side check is the caller's tenant.
- `DocumentRenditionService.get` (`:51-55`) and `RenditionFileController` (`.../controller/RenditionFileController.java`, from #1250) read by tenant only.
- Ruling of 2026-12-06 (drg): role checks are the access control; no account or owner scoping; no `account_id` claim; existing tenant scoping unchanged. Hidden or cross-tenant resources answer 404; a missing role answers 403 from the role gate.
- So "ownership" below means: the quote exists and belongs to the caller's tenant, as quote-service sees it. It does not mean the caller is the quote's owner or account.

## Options

| Option | What it does | Cost and risk |
| --- | --- | --- |
| A. document-generation reads quote-service | `generate` asks quote-service for the quote (tenant-scoped) and takes the customer id from the answer | New synchronous edge (G07); quote-service must expose a tenant-scoped read for this caller; latency and availability coupling |
| B. quote-service calls document-generation | quote-service validates, then calls `generate` with a trusted service token | Inverts the current API; the user-facing route would go through quote-service; larger change |
| C. event-fed projection | document-generation keeps a tenant-keyed projection of quotes from quote events and checks it | No synchronous call; the projection can lag, so a fresh quote may be refused; needs a migration (V1_9) and backfill (G04) |
| D. keep caller-supplied values | No change | Fails AC-5 |

## Recommendation (proposal)

Option A, limited to a tenant-scoped existence read, plus these changes in one follow-up slice:

1. `generate` verifies the quote exists in the caller's tenant; otherwise 404.
2. `customerId` is derived from the quote. Open question: remove the field from the request, or accept it and reject a mismatch.
3. Rendition read stays tenant-scoped (existing rule). No creator, owner or account rule, per the ruling.
4. QuoteAccepted-created jobs already carry the event's tenant (#1251) and need no change. Legacy jobs and renditions without a tenant stay unreadable (404).

No migration is expected for option A. Option C needs the next free document-generation migration. V1_7 and V1_8 are on `main`; recheck open PRs for V1_9 before use.

## Red tests to write first

- `generateRefusesQuoteOfAnotherTenant`: 404, no job, rendition or selected-clause rows created.
- `generateRefusesUnknownQuote`: 404, nothing created.
- `generateDerivesCustomerFromQuote`: a request carrying another customer id is rejected or ignored (per the open question) and the stored customer id equals the quote's.
- `renditionReadOutsideScopeIs404`: another tenant's rendition, its file list and its file content are all 404.
- `renditionReadInTenantStillWorks`: same-tenant read is 200.
- `quoteServiceUnavailableFailsClosed`: the check cannot be answered, so no job is created.
- Real security chain: role-less caller 403 on generate, rendition and file routes; anonymous 401.

## Open questions for drg

1. Option A, B, C or D?
2. `customerId`: remove from the request, or reject a mismatch?
3. Do QuoteAccepted-created jobs and legacy rows need anything beyond the current tenant rule?
4. Which roles may generate and read renditions? (Not decided by this brief; the clause role table is a separate proposal.)

## Not verified

Whether quote-service already exposes a tenant-scoped read suitable for this caller; how quote-service treats service tokens on that read; runtime behaviour of any of the above.
