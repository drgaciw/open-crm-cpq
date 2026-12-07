# DRG-685 (`[UI-CPQ-01]`) CPQ Guided Quote Wizard — DRG-707–710 Acceptance Verification Report

- **Epic:** `DRG-685` (`[UI-CPQ-01]` CPQ UI Wizard: Lead-to-Fulfillment Guided Workflow)
- **Governance Rulings:** Accepted `docs/plans/drg-705-wizard-state-matrix-decision-brief.md` (`:3-5`), `DEC-006`, and `DEC-011` (Gates 0–5 & Uniform Stage Component I/O Contract)
- **Verified Base SHA:** `84e98859035866bcd48d9aa1b7121f7beaa36d28` (`84e98859` — `factory(wave-06): merge w03 - DRG-709 approval/acceptance and DRG-710 handoff/limits stages`)
- **Verification Scope:** Strictly read-only line-by-line code/config audit + Vitest execution on `84e98859`. Zero modifications to `frontend/**`, `backend/**`, `docs/adr/**`, `docs/plans/drg-705-*`, or `docs/plans/drg-706-*`.
- **Gate Verdict on `84e98859`:**
  - **DEC-011 Gates 0–4 (`DRG-705`, `DRG-706`, `DRG-707`, `DRG-708`, `DRG-709`, `DRG-710`):** **PASS — VERIFIED ON `84e98859`** (23/23 `cpq-quotes` test files, **433/433 Vitest tests PASS**, zero contract or hold violations).
  - **DEC-011 Gate 5 (Wave 07 Shell Integration + `DRG-711` Playwright Browser Journey + Post-Merge Full CI):** **IN-FLIGHT IN WAVE 07 (`W07.1` / `W07.2`)** — NOT YET MERGED ON `84e98859`; see §6 for the post-merge Gate 5 verification checklist.

---

## 1. Base-SHA Honesty & Story Status Rollup (`84e98859`)

| Story | Title | Status on `84e98859` | Verified Landed Evidence (`84e98859`) |
|---|---|---|---|
| `DRG-705` | `[UI-CPQ-01.1]` Wizard state matrix & server-authoritative service | **LANDED & VERIFIED** | `docs/plans/drg-705-wizard-state-matrix-decision-brief.md:3-5,52-93`; `frontend/libs/cpq/quotes/src/lib/quote-wizard/wizard-state.ts:10-207`; `quote-wizard-state.service.ts:1-145` (**66 Vitest tests PASS**: 43 + 23). |
| `DRG-706` | `[UI-CPQ-01.2]` Wizard shell & CRM/Quotes entry points | **LANDED & VERIFIED** | `docs/plans/drg-706-wizard-shell-acceptance-verification.md:3-8,14-21`; `quote-wizard-shell.component.ts` + 4 CRM/Quotes entry points (**17 shell tests PASS**; full 21/21 Nx CI 1,619 tests verified in Wave 05). |
| `DRG-707` | `[UI-CPQ-01.3]` Configure & bundle stage (`S2`) | **LANDED & VERIFIED** | Merge `ba048f90` (`43a64416`): `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/configure/**` (4 files, **11 Vitest tests PASS**: 4 adapter + 7 component). |
| `DRG-708` | `[UI-CPQ-01.4]` Pricing & quote review stage (`S3`/`S4`) | **LANDED & VERIFIED** | Merge `def05591` (`72e1c329`): `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/pricing/**` (4 files, **23 Vitest tests PASS**: 15 adapter + 8 component). |
| `DRG-709` | `[UI-CPQ-01.5]` Approval & acceptance stage (`S5`/`S6`) | **LANDED & VERIFIED** | Merge `84e98859` (`27dd603b`): `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/approval/**` (4 files, **36 Vitest tests PASS**: 10 adapter + 26 component). |
| `DRG-710` | `[UI-CPQ-01.6]` Handoff & capability limits stage (`S6`/`TERMINAL`) | **LANDED & VERIFIED** | Merge `84e98859` (`27dd603b`): `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/handoff/**` (4 files, **21 Vitest tests PASS**: 9 helper + 12 component). |
| `W07.1` | Single-owner shell wiring + S1 create + `index.ts` exports | **IN-FLIGHT IN WAVE 07** | Owned by `w01` (`quote-wizard-shell.component.ts`, `quote-wizard-shell.component.spec.ts`, `index.ts`). **Not yet merged on `84e98859`** — zero post-merge citations fabricated here. |
| `DRG-711` | `[UI-CPQ-01.7]` Playwright browser journey acceptance (`W07.2`) | **IN-FLIGHT IN WAVE 07** | Owned by `w02` (`frontend/e2e/uat-cpq-wizard.mjs`, `--mode=mock` vs `--mode=live`). **Not yet merged or executed on `84e98859`** — zero Playwright outcomes fabricated here. |

---

## 2. Uniform Stage Component I/O Contract Verification (`84e98859`)

All 4 Wave 06 stage components conform verbatim to the locked Wave 06 Uniform Stage Component I/O Contract (`standalone: true`, `ChangeDetectionStrategy.OnPush`, signal inputs `quote`/`wizardState`/`busy`, outputs `quoteUpdated`/`reloadRequested`/`conflictDetected`/`stageError`):

| Stage Component | Selector & Decorator | Signal Inputs (`quote`, `wizardState`, `busy`) | Outputs (`quoteUpdated`, `reloadRequested`, `conflictDetected`, `stageError`) | Status |
|---|---|---|---|---|
| `DRG-707` `WizardConfigureStageComponent` | `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/configure/wizard-configure-stage.component.ts:47-50` (`cpq-wizard-configure-stage`, `standalone: true`, `OnPush`) | `:673-675` | `:677-680` | **PASS** |
| `DRG-708` `WizardPricingStageComponent` | `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/pricing/wizard-pricing-stage.component.ts:52-54` (`cpq-wizard-pricing-stage`, `standalone: true`, `OnPush`) | `:902-904` | `:907-910` | **PASS** |
| `DRG-709` `WizardApprovalStageComponent` | `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/approval/wizard-approval-stage.component.ts:56-58` (`cpq-wizard-approval-stage`, `standalone: true`, `OnPush`) | `:394-396` | `:398-401` | **PASS** |
| `DRG-710` `WizardHandoffStageComponent` | `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/handoff/wizard-handoff-stage.component.ts:41-43` (`cpq-wizard-handoff-stage`, `standalone: true`, `OnPush`) | `:318-320` | `:322-325` | **PASS** |

---

## 3. DEC-011 Gate 0–4 Acceptance Verification Matrix (`84e98859`)

Every `file:line` citation below was verified directly against `84e98859`.

### 3.1 Gate 0 — Standing Holds & Engineering Hygiene

| Gate 0 Invariant | Status | Verified Evidence (`84e98859`) |
|---|---|---|
| Wave 06 diff strictly disjoint (`stages/{configure,pricing,approval,handoff}/**` ONLY) | **PASS** | `git diff 608c25cc..84e98859 --name-status` contains strictly 16 added (`A`) files under `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/{approval,configure,handoff,pricing}/`; zero edits to `quote-wizard-shell.component.ts`, `index.ts`, `quote.service.ts`, `quotes.routes.ts`, `app.routes.ts`, `frontend/proxy.conf.json`, `frontend/package.json`, `frontend/package-lock.json`, or `backend/**`. |
| `frontend/proxy.conf.json` unchanged and targets `:8080` | **PASS** | `frontend/proxy.conf.json:1-26` (`/api` `:2-7`, `/oauth2` `:8-13`, `/login/oauth2` `:14-19`, `/logout` `:20-25` all target `http://localhost:8080`). |
| Zero NgRx dependencies or imports | **PASS** | `frontend/package.json:1-84` has 0 `@ngrx/*` packages (Angular `22.3.2` `:25-34`, Nx `24.0.7` `:70`, Vitest `^5.0.0` `:79`); 0 NgRx matches across all 16 files under `stages/**`. |
| Zero `localStorage` / `sessionStorage` authority in production code | **PASS** | 0 matches across all 8 production files in `stages/**`; zero-storage assertions explicitly covered in `wizard-configure.adapter.spec.ts:198-225`, `wizard-configure-stage.component.spec.ts:159-188`, `wizard-pricing.adapter.spec.ts:410-425`, `wizard-pricing-stage.component.spec.ts:161-198`, and `wizard-handoff-stage.component.spec.ts:105-161`. |
| Zero Jasmine spies (`TestBed` + `vi.fn()`/`vi.spyOn()` only) | **PASS** | 0 matches for `jasmine.`, `createSpy`, `and.returnValue`, `and.callFake`, or bare `spyOn(` across all 8 Wave 06 spec files (and all 3 DRG-705/DRG-706 wizard spec files). |
| User-facing copy uses **"Opportunities"** (never `"Deals"`) | **PASS** | Internal route `['/deals']` is paired with `"Opportunities"` copy across `wizard-configure-stage.component.ts:155-157,418`, `wizard-pricing-stage.component.ts:128-130,558-560`, `wizard-approval-stage.component.ts:45`, and `wizard-handoff-stage.component.ts:256-263`; 0 user-facing `"Deal"`/`"Deals"` strings. |
| Zero `window.prompt` / `window.confirm` / `window.alert` | **PASS** | 0 matches across all 8 production files in `stages/**` (inline rejection reason input used in `wizard-approval-stage.component.ts:254-269`). |

### 3.2 Gate 1 — `DRG-707` Configure & Bundle Stage (`S2`, `stages/configure/**`)

| Requirement (`DEC-011` Gate 1 & Wave 06 `W06.1`) | Status | Verified Evidence (`84e98859`) |
|---|---|---|
| Reuses `ProductService`, `ProductBundleService`, and `QuoteService` line-item APIs only; zero configuration-session client (`DRG-705` Q3) | **PASS** | `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/configure/wizard-configure.adapter.ts:4-14,146-162` imports & injects `ProductService` (`@frontend/cpq-catalog`), `ProductBundleService` (`@frontend/cpq-product-bundles`), and `QuoteService` (`../../../quote.service`); calls `search`/`list` (`:171,173,178`) and `addLineItem`/`updateLineItem`/`removeLineItem` (`:188,204,221,231`, sequential `concat` for bundle lines `:203-206`). Zero configuration-session clients. |
| Zero duplicate validation rules; zero client-generated line IDs | **PASS** | `wizard-configure.adapter.ts:50-64` (`buildProductLineRequest`), `:72-114` (`buildBundleLineRequests`), `:117-136` (`buildLineUpdateRequest`) normalize quantity only (`>= 1`) and emit `LineItemCreateRequest` with zero client `id`/`uuid` fields. |
| Renders authoritative server lines (`id`/`uuid`/`lineNumber`/`configurationHash`); emits `reloadRequested` after mutations | **PASS** | `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/configure/wizard-configure-stage.component.ts:686` (`serverLines`), `:189-214` (`@for (line of serverLines(); track line.id)`, `configure-line-row-{{line.id}}`, `configure-line-uuid-{{line.id}}`, `configurationHash`); `onAddProduct` (`:747-759`), `onAddBundle` (`:761-772`), `onUpdateQuantity` (`:774-793`), and `onRemoveLine` (`:795-806`) emit `reloadRequested` (`:756,769,789,803`). |
| Explicit HTTP `409` conflict banner + non-409 H1 `role="alert"` banner with owning-screen links | **PASS** | `wizard-configure.adapter.ts:17-47` (`isHttpConflictError`, `formatConfigureHttpError`), `:250-258` (`recordMutationFailure`); `wizard-configure-stage.component.ts:96-125` (`configure-conflict-banner`, `configure-conflict-reload-btn`), `:126-161` (`configure-error-banner` with links to `/catalog`, `/product-bundles`, `['/quotes', quote().id]`, `/deals` labeled `"Opportunities"`), `:814-818` (`conflictDetected` / `stageError`). |
| Read-only / locked when `TERMINAL`, `QUOTE_CLOSED`, or `busy()` | **PASS** | `wizard-configure-stage.component.ts:28-33` (`READ_ONLY_STATUSES`), `:688-697` (`isReadOnlyQuote`, `isLocked`), `:77-82` (`configure-readonly-badge`), disabled inputs/buttons (`:228,235,248,341,349,398`). |
| Vitest coverage (`TestBed` + `vi.fn()`) | **PASS** | **11 tests PASS**: `wizard-configure.adapter.spec.ts:136-265` (4 tests) + `wizard-configure-stage.component.spec.ts:159-333` (7 tests covering product add, bundle add, qty update/remove, server reload identity retention, 409 conflict, 422 canonical rule error, terminal/`busy` lock). |

### 3.3 Gate 2 — `DRG-708` Pricing & Quote Review Stage (`S3`/`S4`, `stages/pricing/**`)

| Requirement (`DEC-011` Gate 2 & Wave 06 `W06.2`) | Status | Verified Evidence (`84e98859`) |
|---|---|---|
| Reuses `QuoteService` (`calculate`, `update`, `submit`) + read-only `PriceBookService`; zero client-side pricing math; zero ramp flag flips | **PASS** | `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/pricing/wizard-pricing.adapter.ts:4-7,442-503` delegates to `QuoteService` (`calculate` `:464`, `update` `:480`, `submit` `:493`) and read-only `PriceBookService` (`listByRegion` `:456`, `list` `:459`); `buildCommercialUpdateRequest` (`:125-152`) sends commercial fields only (`durationInMonths`, `region`, `validUntil`, `notes`), never totals/status. |
| Fail-closed `STALE_PRICE` & `canSubmit` enforcement (`DRG-705` Q1) | **PASS** | `wizard-pricing.adapter.ts:282-317` (`evaluateStalePrice`: `NO_LINES`, `TOTAL_MISSING`, `RAMP_SCHEDULE_STALE`, `WIZARD_STALE_REFUSAL`, `COMMERCIAL_EDITS_DIRTY`, `REPRICE_REQUIRED_AFTER_UPDATE`), `:355-405` (`evaluateSubmitEligibility` blocking on all stale/dirty/unrepriced/refusal/busy/conflict conditions); `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/pricing/wizard-pricing-stage.component.ts:966-973`, `:274-288` (`[disabled]="!submitEligibility().canSubmit"`), `:145-160` (`pricing-stale-banner`), `:403-407` (`pricing-reprice-required-badge`), `:1066` (sets `needsRepriceAfterEdit(true)` after `update`), `:1123` (clears only after successful `calculate`). |
| HTTP `409` classification via `refusalForConflict` + Reload recovery preserving server IDs | **PASS** | `wizard-pricing.adapter.ts:241-276` (`classifyPricingError` calls `refusalForConflict` at `:250` mapping `RAMP_SCHEDULE_STALE` -> `STALE_PRICE` and other 409s -> `VERSION_CHANGED`), `:184-227` (`formatPricingHttpError`); `wizard-pricing-stage.component.ts:74-104` (`pricing-conflict-banner`, `pricing-conflict-identity` `:85-88`, `pricing-reload-quote-btn` `:91-101`), `:1168-1171` (`conflictDetected.emit`). |
| Authoritative totals/line breakdown + non-409 error banner with owning-screen links | **PASS** | `wizard-pricing-stage.component.ts:163-308` (server totals/ARR/TCV/ACV/exitArr/`rampGovernance`), `:311-392` (line rows with `data-line-id`/`data-line-uuid` `:351-352`), `:107-142` (`pricing-error-banner` linking to `/price-books`, `/pricing/simulator`, `['/quotes', quote().id]`, `/deals` labeled `"Opportunities"`), `:1173-1174` (`stageError.emit`). |
| Vitest coverage (`TestBed` + `vi.fn()`) | **PASS** | **23 tests PASS**: `wizard-pricing.adapter.spec.ts:121-426` (15 tests across stale/submit eligibility, commercial request diff, 409/H1 classification, delegation) + `wizard-pricing-stage.component.spec.ts:161-470` (8 tests covering calculate/submit, dirty-edit reprice loop, stale/refusal/busy blocks, 409 `VERSION_CHANGED` & `RAMP_SCHEDULE_STALE` reload recovery, 503 banner). |

### 3.4 Gate 3 — `DRG-709` Approval & Acceptance Stage (`S5`/`S6`, `stages/approval/**`)

| Requirement (`DEC-011` Gate 3 & Wave 06 `W06.3`) | Status | Verified Evidence (`84e98859`) |
|---|---|---|
| Routes `submit`/`approve`/`reject`/`send`/`accept` strictly via `QuoteService` BFF; **ZERO** direct `/api/v1/approvals/**` writes | **PASS** | `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/approval/wizard-approval.adapter.ts:2,5,94-126` injects `QuoteService` only (zero `HttpClient`), delegating `submit` (`:98-100`), `approve` (`:102-104`), `reject` (`:106-109`), `send` (`:111-113`), `accept` (`:115-117`). Proven via `HttpTestingController` in `wizard-approval.adapter.spec.ts:50-53,55-120` and `wizard-approval-stage.component.spec.ts:524-556`. |
| Optional ADR-015 advisory `getTierSuggestion` is fail-open & non-blocking | **PASS** | `wizard-approval.adapter.ts:123-125` (`catchError(() => of(null))`); `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/approval/wizard-approval-stage.component.ts:220-252` (`approval-advisory-btn`, `approval-advisory-badge` `role="note"` labeled `"Advisory"`), `:621-638`. Specs: `wizard-approval.adapter.spec.ts:122-158`, `wizard-approval-stage.component.spec.ts:469-521`. |
| **Strict Accept Guard (`DRG-709` AC-3):** `canAccept` true ONLY for `APPROVED` or `SENT`, `refusal === null`, `!rampScheduleStale`, `!busy()`, `!actionPending()` | **PASS** | `wizard-approval-stage.component.ts:415-421` (`isLocked`), `:458-467` (`canAccept`); `canSend` strictly `APPROVED` only (`:447-456`); `canApproveReject` strictly `IN_REVIEW` only (`:436-445`) with inline optional reject reason (`:254-269`). Specs: `wizard-approval-stage.component.spec.ts:211-317` (all 7 disallowed statuses + stale/refusal/busy checks). |
| Explicit pending, ready, rejected, blocking, `403`, `409`, and `503` states with `/approvals` and `/quotes/:id` links | **PASS** | `wizard-approval-stage.component.ts:97-120` (`approval-conflict-banner` + `approval-reload-btn`), `:122-138` (`approval-error-banner` + `/approvals` & `/quotes/:id` links), `:140-153` (`approval-blocking-notice`), `:155-175` (`approval-pending-panel`), `:177-196` (`approval-ready-panel`), `:198-218` (`approval-rejected-panel`), `:340-357` (footer links), `:667-674` (`conflictDetected`/`stageError`); `wizard-approval.adapter.ts:43-87` (`isConflictError`, `classifyConflict`, `formatStageError`). |
| Vitest coverage (`TestBed` + `vi.fn()`) | **PASS** | **36 tests PASS**: `wizard-approval.adapter.spec.ts:55-217` (10 tests) + `wizard-approval-stage.component.spec.ts:118-556` (26 tests covering all 5 transitions, `canAccept`/`canSend` matrix, panels, `403`/`409`/`503`, fail-open advisory, and real-`QuoteService` zero-`/api/v1/approvals` proof). |

### 3.5 Gate 4 — `DRG-710` Handoff & Capability Limits Stage (`S6`/`TERMINAL`, `stages/handoff/**`)

| Requirement (`DEC-011` Gate 4 & Wave 06 `W06.3`) | Status | Verified Evidence (`84e98859`) |
|---|---|---|
| Read-only artifact summary for `ACCEPTED`, `PENDING_APPROVAL`, `READY_FOR_ACCEPTANCE`, `REJECTED`, `EXPIRED`, `CANCELLED`, and `IN_PROGRESS` | **PASS** | `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/handoff/wizard-capability-limits.ts:77-204` (`deriveHandoffSummary`); `frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/handoff/wizard-handoff-stage.component.ts:54-67` (`handoff-outcome-banner`), `:69-120` (`handoff-artifact-summary` displaying quote number, ID, status, version, currency/total, line count, dates). |
| Read-only PDF documents via `QuoteService.listDocuments(quote.id)` with explicit `503`/error/empty/loading handling | **PASS** | `wizard-handoff-stage.component.ts:122-188` (`handoff-documents-card`, `handoff-documents-loading` `:130-139`, `handoff-documents-error` `role="alert"` + Retry `:140-170`, `handoff-documents-empty` gated on confirmed read `:171-175`, read-only `handoff-documents-list` `:176-186`), `:365-397` (`effect` calling `listDocuments` with `onCleanup` unsubscribe, emitting `conflictDetected` on 409 `:388-390` and `stageError` `:391`); `wizard-capability-limits.ts:230-262` (`formatArtifactError` `503`/`0` `unavailable: true`, `isArtifactConflictError`). |
| Explicit Capability Limits panel (`Order orchestration`, `Subscription activation`, `Contract / Asset S4 apply`) — **NEVER** reports fulfillment complete, **ZERO** kickoff buttons | **PASS** | `wizard-capability-limits.ts:46-71` (frozen `DOWNSTREAM_CAPABILITY_LIMITS`: `order-orchestration` `:47-54`, `subscription-activation` `:55-62`, `contract-asset-s4-apply` `:63-70`, all `Held in this release`); `wizard-handoff-stage.component.ts:190-224` (`handoff-capability-limits`, `handoff-non-completion-notice` `role="note"` `:198-209`). Only `<button>` elements in the component are read-only `handoff-documents-retry` (`:160`) and `handoff-reload-btn` (`:264`). |
| Owning-screen read-only links including `/deals` labeled **"Opportunities"** | **PASS** | `wizard-handoff-stage.component.ts:226-274` (`handoff-links`: `/quotes/:id` `:231-239`, `/approvals` `:240-247`, `/quotes` `:248-255`, `/deals` labeled `"Opportunities"` `:256-263`, `handoff-reload-btn` `:264-273`). |
| Vitest coverage (`TestBed` + `vi.fn()`) | **PASS** | **21 tests PASS**: `wizard-capability-limits.spec.ts:44-172` (9 tests) + `wizard-handoff-stage.component.spec.ts:105-353` (12 tests covering `ACCEPTED`, `PENDING_APPROVAL`/`EXPIRED`/`CANCELLED`/`REJECTED`, zero kickoff buttons, `503`/`0`/`409` document errors + Retry, confirmed empty, `onCleanup` cancellation, Reload + `busy`, and `"Opportunities"` copy). |

---

## 4. Executed `cpq-quotes` Vitest Verification on `84e98859`

Executed read-only in `/home/nimo/worktrees/factory-live/open-crm-cpq/20261207-123040/w03/frontend`:
- **Command:** `CI=true NX_DAEMON=false NX_TUI=false npx nx test cpq-quotes --skip-nx-cache --outputStyle=stream </dev/null`
- **Result:** **PASS — 23 test files passed (23), 433 tests passed (433), 0 failed** (`Duration 4.86s`, Nx total `7.8s`).

| Story / Suite Group | Spec Files (`frontend/libs/cpq/quotes/src/lib/...`) | Test Files | Tests Passed |
|---|---|---:|---:|
| `DRG-705` State Machine & Service | `quote-wizard/wizard-state.spec.ts` (43), `quote-wizard/quote-wizard-state.service.spec.ts` (23) | 2 | 66 |
| `DRG-706` Wizard Shell | `quote-wizard/quote-wizard-shell.component.spec.ts` (17) | 1 | 17 |
| `DRG-707` Configure Stage (Wave 06) | `stages/configure/wizard-configure.adapter.spec.ts` (4), `wizard-configure-stage.component.spec.ts` (7) | 2 | 11 |
| `DRG-708` Pricing Stage (Wave 06) | `stages/pricing/wizard-pricing.adapter.spec.ts` (15), `wizard-pricing-stage.component.spec.ts` (8) | 2 | 23 |
| `DRG-709` Approval Stage (Wave 06) | `stages/approval/wizard-approval.adapter.spec.ts` (10), `wizard-approval-stage.component.spec.ts` (26) | 2 | 36 |
| `DRG-710` Handoff Stage (Wave 06) | `stages/handoff/wizard-capability-limits.spec.ts` (9), `wizard-handoff-stage.component.spec.ts` (12) | 2 | 21 |
| **Wizard Subtotal (`DRG-705`–`DRG-710`)** | **11 wizard spec files (Wave 06 stage subtotal: 8 files / 91 tests)** | **11** | **174** |
| Existing `cpq-quotes` Regression Specs | `quotes.spec.ts` (1), `quote.service.spec.ts` (26), `quotes-list` (24 + 5), `quotes-create` (13), `quotes-detail` (88), `quote-header-edit` (22), `quote-ramp-editor` (57), `quote-documents-panel` (9), `quote-reject-dialog` (3), `quote-comparison` (2 + 9) | 12 | 259 |
| **Total `cpq-quotes` on `84e98859`** | **All 23 spec files** | **23** | **433** |

---

## 5. Landed Wave 06 File Inventory (`608c25cc..84e98859`)

- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/approval/wizard-approval-stage.component.spec.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/approval/wizard-approval-stage.component.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/approval/wizard-approval.adapter.spec.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/approval/wizard-approval.adapter.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/configure/wizard-configure-stage.component.spec.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/configure/wizard-configure-stage.component.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/configure/wizard-configure.adapter.spec.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/configure/wizard-configure.adapter.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/handoff/wizard-capability-limits.spec.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/handoff/wizard-capability-limits.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/handoff/wizard-handoff-stage.component.spec.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/handoff/wizard-handoff-stage.component.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/pricing/wizard-pricing-stage.component.spec.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/pricing/wizard-pricing-stage.component.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/pricing/wizard-pricing.adapter.spec.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/stages/pricing/wizard-pricing.adapter.ts`

---

## 6. In-Flight Wave 07 Deliverables & Post-Merge Gate 5 Verification Checklist

The following items are **IN-FLIGHT IN WAVE 07** (not landed on `84e98859`, and therefore **not** marked passed in this base-SHA audit):

1. **`W07.1` (Single Shell Owner — `w01`):** Wires all 4 Wave 06 stage components + inline S1 draft-quote creation into `frontend/libs/cpq/quotes/src/lib/quote-wizard/quote-wizard-shell.component.ts`, exports stages/adapters from `frontend/libs/cpq/quotes/src/index.ts`, and expands `quote-wizard-shell.component.spec.ts`.
2. **`W07.2` (`DRG-711` Playwright Browser Journey Harness — `w02`):** Authors `frontend/e2e/uat-cpq-wizard.mjs` with strict `--mode=mock` (`MOCKED_TRANSPORT_PROOF`, journeys J1–J6) vs `--mode=live` (`LIVE_SERVICE_PROOF`, fail-closed on `503`/auth/empty fallback).

### Post-Merge Gate 5 Verification Checklist (for `open-crm-cpq-orch` & `open-crm-cpq-dec`)

After merging `w01` -> `w02` -> `w03` onto `factory/20261207-123040/integration`, verify every Gate 5 item before final `DRG-685` sign-off:

- [ ] **Full-Workspace Frontend CI (`--all` 21 Nx projects):** Run `CI=true NX_DAEMON=false NX_TUI=false bash scripts/ci/frontend.sh </dev/null` and confirm exit `0` across `build` (`1/1`), `lint` (`21/21`), `typecheck` (`21/21`), and `test` (`21/21`, including expanded `quote-wizard-shell.component.spec.ts`).
- [ ] **Real Chromium Mocked-Transport Proof (`--mode=mock`):** Boot an isolated Angular dev server on a free port (e.g. `4307`), execute `node frontend/e2e/uat-cpq-wizard.mjs --mode=mock --base-url=http://localhost:4307`, verify all 6 journeys (J1 Happy Path, J2 Reload/URL-only resume with `localStorage.length === 0 && sessionStorage.length === 0`, J3 Stale Price refusal + Recalculate, J4 `403` Denied Action, J5 HTTP `409` Version Conflict + Reload recovery, J6 Keyboard Nav & `503`/Error recovery) PASS with `approvalDirectWritesCount === 0`, then cleanly stop the `:4307` server.
- [ ] **Live-Service Proof Separation (`--mode=live`):** Confirm `--mode=live` is strictly separated from `--mode=mock` and fails closed when CPQ backend services (`quote-service`, `gateway-service`) are down — never counting empty lists or `503` fallbacks as live proof.
- [ ] **Standing-Hold Diff Guard (`608c25cc..HEAD`):** Confirm `git diff 608c25cc..HEAD --name-status` has zero edits to `frontend/proxy.conf.json` (`:8080`), `frontend/package.json`, `frontend/package-lock.json`, `frontend/apps/crm/src/app/app.routes.ts`, or `backend/**`.

---

## 7. Known Verification Gaps (Explicit Disclosure)

1. **Wave 07 Integration & Playwright Execution Not Yet Run on `84e98859`:** `W07.1` shell wiring and `W07.2` (`DRG-711` `frontend/e2e/uat-cpq-wizard.mjs`) are developed concurrently in Wave 07; full post-merge `scripts/ci/frontend.sh` and Chromium `--mode=mock` Playwright execution occur on `factory/20261207-123040/integration` after Wave 07 merge. Live-service browser UAT (`--mode=live` and existing `uat-cdk-ux.mjs` / `uat-crm-smoke.mjs` / `uat-full.mjs` / `uat-jev-local.mjs`) requires a booted live gateway + CRM + CPQ stack.
2. **GitNexus Index Absent in Isolated Worktree:** `.gitnexus/` is not present inside `/home/nimo/worktrees/factory-live/open-crm-cpq/20261207-123040/w03`, so GitNexus `impact` / `detect-changes` could not be executed locally. All symbol, I/O contract, BFF-boundary, and file-ownership checks were verified directly via `git diff`, `rg`, line-by-line inspection, and Vitest on `84e98859`.
