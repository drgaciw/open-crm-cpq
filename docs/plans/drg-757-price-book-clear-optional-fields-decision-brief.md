# DRG-757 — Price book update: clearing optional fields (Region, Expiration date) — Decision brief

**Status:** Proposed
**Story:** DRG-948 (this brief). **Blocks:** DRG-757 (H-CPQ-PR-012).
**Owner decision:** ____ (words) at ____ (time)
**Base:** `main` at `f26ed079`. No code changes in this brief.

> Filed by a Claude Code session at drg's request. This is not an owner decision or approval. The status stays
> **Proposed** until drg accepts it (G07).

---

## 1. Summary

DRG-757 (filed 2026-11-15) says the price book edit dialog cannot clear Region or Expiration date. The
dialog reports success, but the API keeps the old values. The issue offers three fixes and asks for an owner
decision first.

**The code on `main` has changed since then.** PR #1059 (`cf767f29`, 2026-11-23) already shipped option (a),
explicit clear flags, from end to end. No decision record or contract-doc update went with it:

- The backend accepts `clearRegion` and `clearExpirationDate` and applies them. See §2.1.
- The dialog sends a clear flag when the user empties a field that had a stored value. See §2.2.
- A unit test and a component test cover the clear path. See §2.4.

The decision left for drg is therefore:

1. **Ratify (a)** as the contract, or replace it with (b) or (c).
2. Decide what DRG-757 still has to deliver: verification, the contract docs, and the residual gaps in §3.

**Proposed default: ratify (a), explicit clear flags.** The rationale is in §5.

---

## 2. What `main` does today (verified, `f26ed079`)

### 2.1 Backend — `pricebook-service`

| Claim | Evidence |
| --- | --- |
| The endpoint is `PUT /api/v1/price-books/{id}`, and it takes a `PriceBookUpdateRequest`. No PATCH exists. | `backend/services/pricebook-service/src/main/java/com/opencrm/pricebook/PriceBookController.java:49-56` |
| The request DTO has the optional fields `name`, `region`, `currency`, `isDefault`, `effectiveDate`, `expirationDate` and `costBookId`. It also has `Boolean clearRegion` and `Boolean clearExpirationDate`, documented as "Explicit clears. Omitting a value keeps the stored field as before." | `.../pricebook/PriceBookUpdateRequest.java:17-37` (clear flags at `:32-34`) |
| The mapper ignores null source properties (`NullValuePropertyMappingStrategy.IGNORE`), so a null or omitted field never overwrites a stored value. | `.../pricebook/PriceBookMapper.java:8`, `updateEntity` at `:28-40` |
| `update` reads the clear flags. If a request sets a value and its clear flag together, it is rejected with `PRICE_BOOK_FIELD_UPDATE_CONFLICT`. | `.../pricebook/PriceBookService.java:69-75` |
| The target region is `clearRegion ? null : (request.region ?? existing.region)`. The target expiration date follows the same rule. The service validates uniqueness and the date range against these targets, then writes them after the mapper runs. | `.../pricebook/PriceBookService.java:78-85`, `:91-93` |
| A published book is rejected before any clear is applied (`ensureNotPublished`). | `.../pricebook/PriceBookService.java:68`, `:311` |
| A blank `region` (`""` or whitespace) is normalised to `null`. Under the merge rule above, that **keeps** the stored region. | `.../pricebook/PriceBookService.java:395-397`, `normalize` at `:450-454` |
| The whole PUT is Admin-only, with or without clear flags. | `backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/PriceBookUpdateSecurityTest.java:40-42` and its tests from `:88` |

The fields are added by PR #1059 (`cf767f29`). Check with
`git log -S clearRegion -- backend/services/pricebook-service`. Quote-service uses the same pattern for its
date fields (`clearStartDate`, `clearEndDate`), so (a) has a precedent in this codebase:
`backend/services/quote-service/src/main/java/com/opencrm/quote/quote/QuoteUpdateRequest.java:38-42` and
`.../quote/quote/QuoteService.java:186-200`.

### 2.2 Frontend — Angular

| Claim | Evidence |
| --- | --- |
| The TypeScript request model mirrors the DTO, including `clearRegion?` and `clearExpirationDate?`. It omits `costBookId`. | `frontend/libs/shared/models/src/lib/pricing.model.ts:285-294` |
| The data-access `update` sends `PUT ${basePath}/${id}` with the request unchanged. | `frontend/libs/cpq/pricing-data-access/src/lib/price-book.service.ts:130-132` |
| The dialog omits empty fields. If Region or Expiration date is emptied **and the book had a stored value**, it sets the matching `clear*` flag. | `frontend/libs/cpq/price-books/src/lib/price-book-edit-dialog/price-book-edit-dialog.component.ts:201-206`, `:214-218` |
| The dialog closes with the returned DTO. The detail page then reloads the book with `getById` and shows "Price book updated". | `.../price-book-edit-dialog.component.ts:222-233`; `frontend/libs/cpq/price-books/src/lib/price-book-detail/price-book-detail.component.ts:534-541` |

### 2.3 Every current caller of `PUT /api/v1/price-books/{id}`

The GitNexus `impact` result is LOW and `lower-bound`: 32 call sites named `update` were dropped because their
receiver type could not be resolved. That run used the main checkout's index, which is 78 commits behind.
Every caller below was confirmed with a text search.

| Caller | Evidence | Sends clear flags? |
| --- | --- | --- |
| Backend controller → service (the only server-side caller) | `PriceBookController.java:54` | n/a |
| Angular `PriceBookService.update`, the only frontend caller. It is used only by the edit dialog. | `price-book.service.ts:130-132`; `price-book-edit-dialog.component.ts:222` | Yes, when a stored value is emptied |
| UAT, through the dialog: `price-books.crud.edit.save` and `price-books.crud.edit.clear-optional-field` | `frontend/e2e/uat/suites/price-books.mjs:293-309`, `:320-338` | Through the UI |
| UAT, direct API call: `…published.api.put-rejected` sends `{name, isDefault}` and expects a rejection | `frontend/e2e/uat/workflows/price-book-immutability.mjs:137-145` | No |
| Gateway routes (pass-through) | `backend/services/gateway-service/src/main/resources/application.yml:83`, `:507` | n/a |

No other service calls this PUT. pricing-service reads price books only through the internal
`/internal/v1/price-books/resolve-batch` endpoint
(`backend/services/pricing-service/src/main/java/com/opencrm/pricing/integration/pricebook/RestPriceBookResolutionClient.java:40`).
The ai-service `PriceBookManagementAgent` makes no HTTP calls; it only generates text
(`backend/services/ai-service/src/main/java/com/opencrm/ai/agent/governance/PriceBookManagementAgent.java:40`).

### 2.4 Tests that exist today

- Unit test `PriceBookServiceTest.clearsExplicitOptionalFieldsAndPreservesOmittedFields`. It checks that `{}` keeps both fields and that the clear flags set them to null
  (`backend/services/pricebook-service/src/test/java/com/opencrm/pricebook/PriceBookServiceTest.java:47-65`).
- Unit test `doesNotApplyExplicitClearsToPublishedPriceBooks` (`PriceBookServiceTest.java:67-85`).
- The C16 security tests for the clear and rename paths (`PriceBookUpdateSecurityTest.java`, from `:88`).
- Component tests: "sends explicit clears for persisted region and expiration date", and "keeps Save and its progress indicator named during the pending update", which also checks the clear flags
  (`frontend/libs/cpq/price-books/src/lib/price-book-edit-dialog/price-book-edit-dialog.component.spec.ts:142-161`, `:181-207`).
- The UAT check `price-books.crud.edit.clear-optional-field` is present (`frontend/e2e/uat/suites/price-books.mjs:320-338`).
  Its header comment (`:321-322`) still describes the defect from before #1059. No run evidence was found for
  it after #1059. UAT is not wired into CI (CLAUDE.md, "Browser UAT").

### 2.5 Contract docs

- No OpenAPI file for pricebook-service is checked in. The spec is generated at runtime by springdoc
  (`backend/services/pricebook-service/pom.xml:60-62`), and the PUT has only an `@Operation` summary
  (`PriceBookController.java:50`). The clear flags carry no `@Schema` description.
- `docs/forge/23-wave-n-architecture.md:80` lists `PriceBookUpdateRequest` as "name, region, currency, isDefault,
  effectiveDate, expirationDate". It has no clear flags, no `costBookId`, and no clear semantics.
- `docs/forge/impl/n1-fe-price-book-header.md:41` still says "optional region/currency/dates omitted when empty".
  That is the behaviour from before #1059.
- `docs/backlog/CPQ_API_CONTRACT_MATRIX.md:107` lists the PUT as `stable`, with no note on clear semantics.

---

## 3. Gaps that remain on `main`

| # | Gap | Evidence | Effect on users |
| --- | --- | --- | --- |
| G1 | `"region": null`, `"region": ""` and `"expirationDate": null` all **keep** the stored value and return 200. A raw API client that expects merge-patch semantics gets a success with no change. | §2.1 (mapper IGNORE, `normalize`) | No current caller does this (§2.3). This is a contract trap, not a live defect. |
| G2 | The dialog sends a clear flag only when the dialog's own copy of the book (`this.data.book`) holds a value. If that copy is stale, for example when another user set Region after the page loaded, emptying the field sends nothing, and the page still shows "Price book updated". | `price-book-edit-dialog.component.ts:204`, `:216`; `price-book-detail.component.ts:534-541` | This is a narrow race. It is the one remaining way for the UI to report success while the value is kept. |
| G3 | The UAT check's header comment is stale. No run evidence was found after #1059. | `price-books.mjs:321-322` | DRG-757's acceptance needs this check to pass. |
| G4 | No test covers `PRICE_BOOK_FIELD_UPDATE_CONFLICT`. | A repo search finds the code only at `PriceBookService.java:74`. | This is a regression risk (C06). |
| G5 | The contract docs and the OpenAPI descriptions do not mention the clear flags (C14, P09). | §2.5 | Callers cannot learn about the flags. |
| G6 | `costBookId` is in the Java DTO but not in the TypeScript model. | `PriceBookUpdateRequest.java:36-37`; `pricing.model.ts:285-294` | This is out of scope for DRG-757. It is noted here only so the doc update in G5 does not repeat the drift. |

---

## 4. The three options

### (a) Explicit clear flags — **already on `main`**

| Aspect | Detail |
| --- | --- |
| Request and DTO shape (ADR-006) | `PriceBookUpdateRequest` stays a plain DTO with `Boolean clearRegion` and `Boolean clearExpirationDate`. A value plus its clear flag returns 400 with `PRICE_BOOK_FIELD_UPDATE_CONFLICT`. The response stays `ApiResponse<PriceBookDto>`, and no entity crosses the boundary. This matches ADR-006 (`docs/adr/ADR-006-entities-never-at-api-boundary.md`, Decision 1). |
| Backward compatibility | The change is additive. Every current caller (§2.3) keeps working without a change. Requests without the flags behave as they did before #1059. |
| Frontend change | Done (§2.2). Optional hardening for G2 is listed in §6. |
| OpenAPI and docs (C14, P09) | Add `@Schema` descriptions to the two flags and to the "null or omitted keeps" rule, and update the three docs in §2.5. Docs only; no wire change. |
| Risk | **Low.** The change has already shipped, has tests, and follows the quote-service precedent (§2.1). Residual risk: each new optional field needs its own flag, and G1 can still surprise raw API clients. Documenting it addresses G1. |

### (b) JSON Merge Patch (RFC 7396): an explicit `null` clears

| Aspect | Detail |
| --- | --- |
| Request and DTO shape (ADR-006) | Add `PATCH /api/v1/price-books/{id}` that consumes `application/merge-patch+json`. The DTO needs to tell "absent" apart from "null". That takes either `JsonNullable<T>` fields (jackson-databind-nullable, not a dependency today) or a `JsonNode` merged onto a DTO snapshot, never onto the entity, to stay inside ADR-006. There is no general merge-patch support in the backend today. `application/merge-patch+json` appears only in one pricing-service test, `RecordContractedPriceJsonWiringTest.java:64`. |
| Backward compatibility | PUT has to stay for the current callers. Running two update verbs side by side doubles the security surface: C16 tests and gateway write-route rate limits. If PUT itself switched to "null clears", every caller that sends `null` would start clearing. None does today, but the change is silent. |
| Frontend change | Add `patch()` to the data-access service, then have the dialog send `region: null` and `expirationDate: null` instead of the flags. Rewrite the component tests. |
| OpenAPI and docs (C14, P09) | A new operation, a new media type and a new DTO schema. Contract-matrix row. Gateway route and rate-limit coverage. |
| Risk | **Medium.** It adds a new dependency or custom merge code. It is a breaking change if applied to PUT, and duplicate machinery if added as PATCH. It also reverses work that has already shipped. |

### (c) Replace-on-PUT for Region and Expiration date only

| Aspect | Detail |
| --- | --- |
| Request and DTO shape (ADR-006) | The DTO is unchanged, minus the flags. For these two fields only, the service treats absent or null as "set to null". Every other field keeps the merge rule. |
| Backward compatibility | **Breaking.** Any PUT that omits Region or Expiration date would wipe them. That includes `price-book-immutability.mjs:141`, which only gets a rejection because the book is published, and any future partial-update client. The current dialog would also have to send both fields on every save. |
| Frontend change | The dialog always sends `region` and `expirationDate`, with null when empty. Drop the clear flags. Rewrite the component tests. |
| OpenAPI and docs (C14, P09) | Document the mixed semantics: two fields are replaced, the rest are merged. This is hard to explain in one schema. |
| Risk | **Medium to high.** The semantics are inconsistent within one DTO, a partial update can silently lose data, and work that has already shipped would be reversed. |

---

## 5. Proposed default: ratify (a)

1. **It is already the behaviour on `main`**, with unit, security and component tests (§2.4). Options (b) and (c)
   would rework a fix that has already shipped.
2. **It is additive and safe for every caller** (§2.3). Options (b) and (c) are breaking or add a second verb.
3. **It has a precedent.** Quote-service uses the same pattern for its own optional dates (§2.1). One clear
   convention across CPQ update DTOs is easier to document under C14.
4. **It fits ADR-006 with no new machinery.** No `JsonNullable` dependency and no merge-patch code are needed.

The known cost is G1: a raw client's `null` or `""` keeps the stored value. This brief proposes documenting that
rule (§6, T-DOC). It does not propose changing it to a 400. A 400 would break `{}`-style partial updates and the
dialog's omit-when-empty behaviour. The option is listed as OQ-2.

If drg prefers (b) as the long-term API style for all CPQ updates, that is a cross-service ADR. It should not
be decided inside DRG-757. DRG-757 would still ratify (a) for now.

---

## 6. Interim UI behaviour (AC-2)

The rule: **the UI must never show "Price book updated" while a cleared field is kept.**

On `main` the main path already holds (§2.2). Only the G2 race can break it. DRG-757 should add this guard in
the dialog, which is a small change:

- After `update` returns, compare the returned `PriceBookDto` with what the user asked for. If `region` or
  `expirationDate` was emptied but the returned DTO still holds a value, **do not close with success**.
  Keep the dialog open, refill the field from the returned DTO, and show the existing `role="alert"` error
  banner (`price-book-edit-dialog.component.ts:68-73`) with this text: "Region could not be removed. The
  price book still holds "<value>". Reload and try again." Use the matching wording for Expiration date.
- Alternatively, the dialog could read the book fresh when it opens instead of trusting
  `this.data.book`. That removes G2 but costs an extra GET. Either fix satisfies AC-2. The guard is proposed
  because it also catches any future backend regression.

If drg instead picks (b) or (c), then until that change ships, the dialog keeps sending the clear flags.
Those already work, so no "block the clear" fallback is needed in either case.

---

## 7. Tests DRG-757 must add (AC-3)

Write the regression tests failing-first against the defect they guard (C06), and give each one a name.

**Backend: C06 regression, `pricebook-service`, `@Tag("unit")`**

1. `PriceBookServiceTest.rejectsValueAndClearForTheSameField`: `{"region":"EU","clearRegion":true}` returns
   `PRICE_BOOK_FIELD_UPDATE_CONFLICT`; `{"expirationDate":"2099-12-31","clearExpirationDate":true}` does the
   same; and `save` is never called. This closes G4.
2. `PriceBookServiceTest.nullAndBlankRegionKeepStoredValue`: `{"region":null}` and `{"region":"  "}` keep
   `NA`. This pins the G1 contract that the docs will state.
3. `PriceBookServiceTest.clearExpirationRevalidatesDateRange`: clearing the expiration date while setting a
   new effective date passes `validateDateRange`.
4. Controller-level: a new MockMvc test (no `PriceBookControllerTest` exists today; `PriceBookUpdateSecurityTest` shows the slice setup) sends PUT with the clear flags and
   checks that the JSON response has `region: null` and `expirationDate: null`. This proves the wire contract,
   which the service-level test alone does not.

**Frontend: C20 component and a11y tests, `price-book-edit-dialog.component.spec.ts`**

5. "does not report success when the returned book still holds a cleared Region": the mocked update returns
   a DTO that still has `region`. The test checks that `dialogRef.close` is **not** called, that `error()`
   names Region, and that the Region field is refilled.
6. The same test for Expiration date.
7. a11y: the guard's banner has `role="alert"` and is announced. Focus stays in the dialog. Save is enabled
   again and keeps its accessible name "Save" (the pattern at `:181-207`).
8. "sends no clear flag when the book had no stored value" (`region: ''` on a book with no region): no
   `clearRegion` key is sent.

**UAT**

9. `price-books.crud.edit.clear-optional-field` (`frontend/e2e/uat/suites/price-books.mjs:320-338`):
   update the stale header comment, run the check against a fresh stack, and attach the run evidence. It must
   pass, and then `H-CPQ-PR-012` is closed. Also add an assertion that the detail card shows an empty Region
   after Save, so the check covers what the user sees as well as the API.

**Docs (C14, P09). Not a test, but part of DRG-757's definition of done.**

- T-DOC: add `@Schema` descriptions to `clearRegion`, `clearExpirationDate` and the "null or omitted keeps"
  rule. Update `docs/forge/23-wave-n-architecture.md:80`, `docs/forge/impl/n1-fe-price-book-header.md:41` and
  `docs/backlog/CPQ_API_CONTRACT_MATRIX.md:107`.

---

## 8. Open questions for drg

- **OQ-1** Can DRG-757 close on verification plus the §6 guard, the §7 tests and the docs? Or does drg want
  more product work, such as a "Clear" button?
- **OQ-2** Should a blank or explicit-null `region` / `expirationDate` stay "keep" (proposed, documented)?
  Or should it be rejected with 400 so that raw clients cannot misread it?
- **OQ-3** Should (a) become the documented convention for all CPQ update DTOs? It is already used by
  quote-service. Or should a cross-service ADR on (b), merge patch, be opened instead? Either way, the
  answer does not block DRG-757.
- **OQ-4** G6 (`costBookId` missing from the TypeScript model): should it be fixed in DRG-757 or filed
  separately? This brief proposes filing it separately.

## 9. Out of scope

- R2, price-book list-row delete, remains **held** (`docs/backlog/CPQ_API_CONTRACT_MATRIX.md:26`). This brief
  does not propose it.
- No code, test or migration changes are made in this PR. It is a docs-only decision record (D-mode).
