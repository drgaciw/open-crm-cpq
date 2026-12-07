# DRG-706 (`[UI-CPQ-01.2]`) Guided Quote Wizard Shell & CRM Entry Points — Acceptance Verification Report

- **Story:** `DRG-706` (`[UI-CPQ-01.2]` Wizard shell and CRM entry points) — Parent: `DRG-685`
- **Prerequisite Verified:** `DRG-705` (`[UI-CPQ-01.1]`, Accepted brief PR #1322 `1b2dc5d0`, landed state machine PR #1325 `88c42b39`)
- **Governance Ruling:** `DEC-006` (Wave 04 Pre-Calibration & DoD Boundaries for `DRG-706`)
- **Verified Base SHA:** `41f6eb7e4a6961bcdb29925c63f8f0905bf8d9e0` (`factory(wave-04): merge w03 - DRG-706 frontend quote wizard shell and CRM entry points`, merging `750718fc3e99569ceac8e1530f1b5d9cd173fbfe` onto `491d5a07`)
- **Verification Scope:** Strictly read-only code/config inspection + full-workspace frontend CI (`scripts/ci/frontend.sh` across `--all` 21 Nx projects). Zero modifications to `frontend/**`, `backend/**`, `scripts/**`, or `frontend/package-lock.json`.
- **Overall Verdict:** **PASS — ACCEPTED (UNIT / BUILD / LINT / TYPECHECK / CONTRACT AUDIT)** (with browser UAT and `.gitnexus/` worktree gaps disclosed explicitly in §6).

---

## 1. Executive Summary

All 6 `DEC-006` Definition-of-Done gates and every `DRG-706` acceptance criterion are **VERIFIED PASS** on `41f6eb7e`:

1. **Full-Workspace Frontend CI (`scripts/ci/frontend.sh` `--all`):** Exited `0` across all **21 Nx projects** — `build` (`1/1` production `crm` bundle), `lint` (`21/21`, 0 errors), `typecheck` (`21/21`, 0 errors), and `test` (`21/21`, **155 Vitest test files / 1,619 tests passed, 0 failed**) with `frontend/package-lock.json` and all tracked files completely untouched.
2. **Single Shell Owner & Route Precedence:** `frontend/apps/crm/src/app/app.routes.ts:45` adds the single `/quote-wizard -> quotes/wizard` redirect under `ShellComponent`, `frontend/libs/cpq/quotes/src/lib/quotes.routes.ts:15-16` registers `wizard` and `:id/wizard` before `:id`, and `frontend/apps/crm/src/app/layout/nav-items.ts` remains untouched.
3. **DRG-705 Server-Authoritative Reuse:** `QuoteWizardShellComponent` wraps landed `QuoteWizardStateService` and `deriveWizardState` (Angular `22.3.2` signals + `HttpClient`, zero NgRx, zero `localStorage`/`sessionStorage` authority).
4. **All 4 Entry Points & Fail-Closed Validation:** Lead Detail, Opportunity (Deal) Detail (using **"Opportunities"** / **"Opportunity"** user-facing copy per `UI-CRM-SLDS-design-contract.md`), Quotes List, and Quotes Detail enter the same wizard flow, guarded by fail-closed `wizard-entry-context.ts` validation.
5. **Accessibility, Keyboard Navigation & Explicit Recovery States:** Verified `<nav aria-label="Quote wizard progress">`, `aria-current="step"`, `aria-disabled="true"`, roving `tabindex`, `ArrowRight`/`ArrowLeft`/`Home`/`End` keyboard handling that never bypasses `!canAdvance()`, and explicit `loading`, `unavailable` (`503`/`0`), `error`, `refusal`, `terminal`, and `empty` S1 views.
6. **Standing Holds Intact:** `frontend/proxy.conf.json:1-26` still targets `http://localhost:8080`, zero `@ngrx/*` dependencies in `frontend/package.json`, zero subscription/asset write UI, zero Jasmine spies, and zero backend/flag/CI edits in `491d5a07..41f6eb7e`.

---

## 2. Full-Workspace Frontend CI Proof (`41f6eb7e`)

### 2.1 Toolchain & Command Summary

Executed from repo root (`/home/nimo/worktrees/factory-live/open-crm-cpq/20261207-123040/w03`) at `41f6eb7e`:

- **Runtime Versions:** Node `v26.13.1`, npm `12.2.3`, Nx Local `v24.0.7`
- **Primary CI Command:** `CI=true NX_DAEMON=false NX_TUI=false bash scripts/ci/frontend.sh </dev/null`
- **Exit Code:** `0` (total duration `1m18s`)
- **Tracked-File Hygiene:** `git status --short --branch -uall` after `npm ci --legacy-peer-deps` and full CI reported clean tree (zero modifications to `frontend/package-lock.json` or any tracked file).

| CI Stage (`scripts/ci/frontend.sh`) | Command | Scope | Result | Duration |
|---|---|---|---|---|
| Dependency Install | `npm ci --legacy-peer-deps` | `frontend/` (772 packages) | **PASS** | `19s` |
| Production Build | `npx nx run-many --target=build --all --parallel=3` | `1/1` (`crm:build:production`) | **PASS** | `4.5s` |
| Lint | `npx nx run-many --target=lint --all --parallel=3` | `21/21` Nx projects | **PASS** | `4.7s` |
| Typecheck | `npx nx run-many --target=typecheck --all --parallel=3` | `21/21` Nx projects | **PASS** | `16.8s` |
| Unit Tests (`--all`) | `npx nx run-many --target=test --all --parallel=3` | `21/21` Nx projects | **PASS** | `29.7s` |

### 2.2 Per-Project Vitest Counts Across All 21 Nx Projects

Captured via read-only uncached streamed run (`CI=true NX_DAEMON=false NX_TUI=false npx nx run-many --target=test --all --parallel=3 --outputStyle=stream --skip-nx-cache </dev/null`, exit code `0`, `30s`):

| # | Nx Project | `lint` | `typecheck` | `test` | Test Files | Tests Passed | Vitest Duration |
|---|---|---|---|---|---:|---:|---:|
| 1 | `cpq-approvals` | PASS | PASS | PASS | 4 | 27 | `1.16s` |
| 2 | `cpq-catalog` | PASS | PASS | PASS | 16 | 167 | `3.43s` |
| 3 | `cpq-contracts` | PASS | PASS | PASS | 5 | 36 | `1.21s` |
| 4 | `cpq-price-books` | PASS | PASS | PASS | 7 | 74 | `1.39s` |
| 5 | `cpq-pricing-customers` | PASS | PASS | PASS | 5 | 43 | `1.17s` |
| 6 | `cpq-pricing-data-access` | PASS | PASS | PASS | 6 | 37 | `508ms` |
| 7 | `cpq-pricing-simulator` | PASS | PASS | PASS | 5 | 57 | `1.51s` |
| 8 | `cpq-pricing-ui` | PASS | PASS | PASS | 1 | 1 | `427ms` |
| 9 | `cpq-product-bundles` | PASS | PASS | PASS | 9 | 62 | `1.54s` |
| 10 | `cpq-quotes` *(DRG-705 / DRG-706)* | PASS | PASS | PASS | 15 | 342 | `6.13s` |
| 11 | `cpq-rule-sets` | PASS | PASS | PASS | 7 | 50 | `1.33s` |
| 12 | `crm` *(Shell / Build 1/1)* | PASS | PASS | PASS | 6 | 42 | `1.10s` |
| 13 | `crm-contacts` | PASS | PASS | PASS | 5 | 41 | `1.16s` |
| 14 | `crm-dashboard` | PASS | PASS | PASS | 2 | 12 | `1.07s` |
| 15 | `crm-deals` *(DRG-706 Opportunity entry)* | PASS | PASS | PASS | 10 | 115 | `2.44s` |
| 16 | `crm-leads` *(DRG-706 Lead entry)* | PASS | PASS | PASS | 6 | 72 | `1.78s` |
| 17 | `crm-organizations` | PASS | PASS | PASS | 6 | 75 | `1.60s` |
| 18 | `shared-data-access` | PASS | PASS | PASS | 10 | 76 | `677ms` |
| 19 | `shared-models` | PASS | PASS | PASS | 5 | 36 | `542ms` |
| 20 | `shared-ui` | PASS | PASS | PASS | 19 | 202 | `1.65s` |
| 21 | `shared-utils` | PASS | PASS | PASS | 6 | 52 | `540ms` |
| **Total** | **21 / 21 Nx projects** | **21/21** | **21/21** | **21/21** | **155** | **1,619** | **0 failed** |

---

## 3. DRG-706 Acceptance Criteria & `DEC-006` Verification Matrix

Every `file:line` citation below was verified directly against commit `41f6eb7e`.

### 3.1 Gate 1 — Single Shell Owner & Route Precedence (`DEC-006` §4.1, `docs/ARCHITECTURE.md:207`)

| Requirement | Status | Verified Evidence (`41f6eb7e`) |
|---|---|---|
| Single shell owner edits `app.routes.ts` under `ShellComponent` | **PASS** | `frontend/apps/crm/src/app/app.routes.ts:5-100` (`ShellComponent`), `:40-44` (`quotes` lazy child), `:45` (`{ path: 'quote-wizard', redirectTo: 'quotes/wizard', pathMatch: 'full' }`). Only 1 line added in `app.routes.ts`. |
| No unauthorized portal/sidebar/nav mutation (`docs/ARCHITECTURE.md:207`) | **PASS** | `frontend/apps/crm/src/app/layout/nav-items.ts:57-64` (`Opportunities`), `:74-81` (`Quotes`) left untouched by `750718fc`; exact-equality nav specs (`nav-tabs.component.spec.ts`, `sidebar.component.spec.ts`) remain green. |
| Static wizard routes registered BEFORE `:id` param route | **PASS** | `frontend/libs/cpq/quotes/src/lib/quotes.routes.ts:8-18`: `''` (`:9-13`), `'new'` (`:14`), `'wizard'` (`:15`), `':id/wizard'` (`:16`), `':id'` (`:17`). Covered by `quote-wizard-shell.component.spec.ts:83-89`. |
| Public library exports exposed cleanly from `@frontend/cpq-quotes` | **PASS** | `frontend/libs/cpq/quotes/src/index.ts:7-32` exports `QuoteWizardShellComponent`, `WIZARD_STAGES`, `WizardStageMeta`, `parseEntryContext`, `parseQuoteIdParam`, `WizardEntryContext`, `WizardEntrySource`, plus DRG-705 `QuoteWizardStateService` and `deriveWizardState`. |

### 3.2 Gate 2 — DRG-705 Server-Authoritative Reuse & ADR-007 Signals (`DEC-006` §4.2)

| Requirement | Status | Verified Evidence (`41f6eb7e`) |
|---|---|---|
| Prerequisite DRG-705 brief is Accepted and code is landed | **PASS** | `docs/plans/drg-705-wizard-state-matrix-decision-brief.md:3-5` (`Status: Accepted`, 2026-12-07), `:52-87` (server-authoritative S1..S6 + `TERMINAL`, 6 refusal codes, zero browser-storage authority). |
| Pure DRG-705 state matrix (`deriveWizardState`, refusal precedence, 409 conflict mapping) reused untouched | **PASS** | `frontend/libs/cpq/quotes/src/lib/quote-wizard/wizard-state.ts:10-34` (types), `:64-74` (`invalidContext`), `:113-179` (`deriveWizardState`), `:185-207` (`REFUSAL_PRECEDENCE`, `pickRefusal`, `refusalForConflict`). `wizard-state.ts` was not modified in `750718fc`. |
| `QuoteWizardStateService` uses Angular 22 `@Service()`, signals + `HttpClient`, zero NgRx | **PASS** | `frontend/libs/cpq/quotes/src/lib/quote-wizard/quote-wizard-state.service.ts:1-2,19-22` (`@Service()`, `inject(HttpClient)`, `/api/v1/quotes`), `:38-58` (`quote`, `readFailed`, `loading`, `lastErrorStatus`, `state`, `stage`, `canAdvance`, `refusal`), `:61-100` (`resume`, `reset`, `apply`, `refresh`, `handleConflict`, `acknowledge`), `:102-145` (`GET /api/v1/quotes/${id}` + `readHttpStatus`). |
| Component-scoped fresh state per shell mount; zero `localStorage`/`sessionStorage` authority | **PASS** | `frontend/libs/cpq/quotes/src/lib/quote-wizard/quote-wizard-shell.component.ts:57-61` (`standalone: true`, `OnPush`, `providers: [QuoteWizardStateService]`). Zero `localStorage`/`sessionStorage` occurrences in `quote-wizard/*.ts` non-spec files; proven by `quote-wizard-shell.component.spec.ts:137-153` (`Storage.prototype.getItem` spy asserted not called) and `quote-wizard-state.service.spec.ts:305-338`. |

### 3.3 Gate 3 — All 4 CRM/Quotes Entry Points & SLDS2 Opportunities Copy (`DEC-006` §4.3)

| Entry Point / Contract | Status | Verified Evidence (`41f6eb7e`) |
|---|---|---|
| **1. Lead Detail** enters `/quotes/wizard` with validated lead context; hidden when `LOST` | **PASS** | `frontend/libs/crm/leads/src/lib/lead-detail/lead-detail.component.ts:122-132` (`data-testid="start-quote-wizard"`), `:592-594` (`canStartQuoteWizard` excludes `status === 'LOST'`), `:596-610` (`onStartQuoteWizard` -> `['/quotes', 'wizard']` with `source: 'lead'`, `leadId`, optional `organizationId`/`customerName`). Spec: `lead-detail.component.spec.ts:208-243`. |
| **2. Opportunity (Deal) Detail** enters `/quotes/wizard` with validated opportunity context; uses **"opportunity"** copy; hidden when `LOST` | **PASS** | `frontend/libs/crm/deals/src/lib/deal-detail/deal-detail.component.ts:56-67` (`data-testid="start-quote-wizard"`, `title="Start guided quote wizard for this opportunity"`), `:353-355` (`canStartQuoteWizard` excludes `stage === 'LOST'`), `:357-374` (`onStartQuoteWizard` -> `['/quotes', 'wizard']` with `source: 'opportunity'`, `dealId`, optional `dealUuid`/`organizationId`/`customerName`). Spec: `deal-detail.component.spec.ts:233-264`. |
| **3. Quotes List** enters `/quotes/wizard` with `{ source: 'quote' }` | **PASS** | `frontend/libs/cpq/quotes/src/lib/quotes-list/quotes-list.component.ts:69-79` (`data-testid="open-quote-wizard"`, label `Guided Quote Wizard`), `:346-348` (`onOpenWizard`). Spec: `quotes-list.component.spec.ts:332-341`. |
| **4. Quotes Detail** resumes existing quote at `/quotes/:id/wizard` | **PASS** | `frontend/libs/cpq/quotes/src/lib/quotes-detail/quotes-detail.component.ts:149-158` (`data-testid="resume-in-wizard"`, label `Resume in Wizard`), `:1198-1204` (`onResumeInWizard` -> `['/quotes', current.id, 'wizard']`). Spec: `quotes-detail.component.spec.ts:1569-1577`. |
| **Fail-closed entry-context & route-param validation** | **PASS** | `frontend/libs/cpq/quotes/src/lib/quote-wizard/wizard-entry-context.ts:18-32` (`POSITIVE_INT`, `parseQuoteIdParam`), `:73-167` (`parseEntryContext` rejects unknown `source`, malformed `organizationId`, missing/non-positive `leadId` or `dealId`, or mixed `leadId`/`dealId` under `source=quote`). |
| **SLDS2 Opportunities copy contract** (`UI-CRM-SLDS-design-contract.md:243,275,494`) | **PASS** | `quote-wizard-shell.component.ts:44,49,164,188,227,307,322,601,649` uses **"Opportunity"** / **"Opportunities"** exclusively in user-facing copy (zero user-facing `"Deal"`/`"Deals"` strings; internal `/deals` route path & `dealId`/`dealUuid` query keys match `AGENTS.md:146`). Spec: `quote-wizard-shell.component.spec.ts:204-231`. |

### 3.4 Gate 4 — Accessibility, Keyboard Navigation & Explicit Recovery States (`DEC-006` §4.4)

| Requirement | Status | Verified Evidence (`41f6eb7e`) |
|---|---|---|
| Accessible progress bar landmark & ARIA state attributes | **PASS** | `quote-wizard-shell.component.ts:34-41` (`WIZARD_STAGES` `S1`..`S6`), `:109-134` (`<nav aria-label="Quote wizard progress" data-testid="wizard-progress-nav">`, `<ol>`, `aria-current="step"` at `:120`, `aria-disabled="true"` at `:121`, roving `tabindex` at `:122`). |
| Keyboard navigation without bypassing `!canAdvance()` | **PASS** | `quote-wizard-shell.component.ts:531-539` (`canAdvance`), `:720-729` (`isStepDisabled`), `:731-749` (`onStepKeydown`: `ArrowRight`, `ArrowLeft`, `Home`, `End` with `preventDefault()` + roving focus only), `:751-777` (`onSelectStep`, `onAdvance` hard-guarded by `!canAdvance()`). Spec: `quote-wizard-shell.component.spec.ts:310-345`. |
| Explicit `loading` state | **PASS** | `quote-wizard-shell.component.ts:143-149` (`data-testid="wizard-loading"`, `role="status"`, `aria-live="polite"`, `mat-spinner`). Spec: `quote-wizard-shell.component.spec.ts:115-135`. |
| Explicit `unavailable` state (`503` / network `0`) with Retry & recovery links | **PASS** | `quote-wizard-shell.component.ts:150-168` (`data-testid="wizard-unavailable"`, `role="alert"`, `aria-live="assertive"`, `wizard-retry`, links to `/quotes`, `/deals` (`Opportunities`), `/leads`), `:541-547` (`isUnavailable`). Spec: `quote-wizard-shell.component.spec.ts:233-252`. |
| Explicit `error` state (malformed `:id`, invalid entry params, `404`/read errors) | **PASS** | `quote-wizard-shell.component.ts:169-192` (`data-testid="wizard-error"`, `role="alert"`, recovery links), `:549-611` (`hasBlockingErrorState`, error headings/messages), `:681-707` (route param & query param wiring failing closed with zero HTTP on invalid `:id`). Specs: `quote-wizard-shell.component.spec.ts:171-202,254-264`. |
| Explicit refusal banner (`VERSION_CHANGED` + Acknowledge, `STALE_PRICE`, `APPROVAL_PENDING`, `APPROVAL_REJECTED`, `QUOTE_CLOSED`) | **PASS** | `quote-wizard-shell.component.ts:43-50` (`REFUSAL_COPY`), `:194-212` (`data-testid="wizard-refusal-banner"`, `wizard-refusal-code`, `wizard-acknowledge`), `:613-637` (`showRefusalBanner`, `canAcknowledgeRefusal`). Specs: `quote-wizard-shell.component.spec.ts:266-307`. |
| Explicit `terminal` banner (`ACCEPTED`/`EXPIRED`/`CANCELLED`/`REJECTED`) & `empty` S1 context | **PASS** | `quote-wizard-shell.component.ts:214-230` (`wizard-terminal-banner`), `:231-288` (`wizard-stage-panel` with `[disabled]="!canAdvance()"`), `:289-342` (`wizard-empty-context` with disabled advance & recovery links). Specs: `quote-wizard-shell.component.spec.ts:155-169,204-231`. |

### 3.5 Gate 5 — Vitest Coverage (`DEC-006` §4.5)

| Spec File | Framework & Hygiene | Test Cases | Coverage Highlights |
|---|---|---:|---|
| `frontend/libs/cpq/quotes/src/lib/quote-wizard/quote-wizard-shell.component.spec.ts` | Vitest `TestBed` + `vi.spyOn()`, 0 Jasmine spies | **17** | Route precedence (`:83`), `parseQuoteIdParam` (`:91`), `parseEntryContext` (`:101`), loading/stage/aria-current (`:115`), reload without storage (`:137`), terminal banner (`:155`), 3 malformed `:id` cases (`:171`), invalid query params (`:194`), empty S1 (`:204`), Opportunities copy (`:217`), 503 + Retry (`:233`), 404 error (`:254`), `VERSION_CHANGED` + Acknowledge (`:266`), `STALE_PRICE`/`APPROVAL_PENDING` (`:289`), keyboard nav (`:310`). |
| `frontend/libs/cpq/quotes/src/lib/quote-wizard/wizard-state.spec.ts` *(DRG-705)* | Vitest, 0 Jasmine spies | **43** | S1..S6 + TERMINAL matrix, refusals, malformed context fail-closed, precedence, 409 mapping. |
| `frontend/libs/cpq/quotes/src/lib/quote-wizard/quote-wizard-state.service.spec.ts` *(DRG-705)* | Vitest `TestBed`, 0 Jasmine spies | **23** | `resume`, 404/re-read preservation, terminal precedence, superseded requests, `VERSION_CHANGED`/409, zero-storage reload (`:305-338`). |
| `frontend/libs/crm/leads/src/lib/lead-detail/lead-detail.component.spec.ts` | Vitest `TestBed` + `vi.spyOn()`, 0 Jasmine spies | **13** *(+2 DRG-706)* | Lead entry navigation (`:208-235`), hidden on `LOST` (`:237-243`). |
| `frontend/libs/crm/deals/src/lib/deal-detail/deal-detail.component.spec.ts` | Vitest `TestBed` + `vi.spyOn()`, 0 Jasmine spies | **13** *(+2 DRG-706)* | Opportunity entry navigation + copy check (`:233-254`), hidden on `LOST` (`:256-264`). |
| `frontend/libs/cpq/quotes/src/lib/quotes-list/quotes-list.component.spec.ts` | Vitest `TestBed` + `vi.spyOn()`, 0 Jasmine spies | **24** *(+1 DRG-706)* | Quotes list `open-quote-wizard` entry (`:332-341`). |
| `frontend/libs/cpq/quotes/src/lib/quotes-detail/quotes-detail.component.spec.ts` | Vitest `TestBed` + `vi.spyOn()`, 0 Jasmine spies | **88** *(+1 DRG-706)* | Quotes detail `resume-in-wizard` navigation (`:1569-1577`). |
| `frontend/apps/crm/src/app/app.spec.ts` | Vitest `TestBed`, 0 Jasmine spies | **5** *(+1 DRG-706)* | `/quote-wizard -> quotes/wizard` shell redirect (`:63-71`). |

### 3.6 Gate 6 — Standing Holds & Architectural Guardrails (`DEC-006` §4.6, `docs/ARCHITECTURE.md:295-320`)

| Standing Hold / Invariant | Status | Verified Evidence (`41f6eb7e`) |
|---|---|---|
| `frontend/proxy.conf.json` unchanged and targets `:8080` | **PASS** | `frontend/proxy.conf.json:1-26` (`/api`, `/oauth2`, `/login/oauth2`, `/logout` all target `http://localhost:8080`); untouched in `491d5a07..41f6eb7e`. |
| Zero NgRx dependencies or imports (`docs/ARCHITECTURE.md:205,303`) | **PASS** | `frontend/package.json:1-84` has 0 `@ngrx/*` entries (Angular `22.3.2` `:25-34`, Vitest `^5.0.0` `:79`, Nx `24.0.7` `:70`); 0 NgRx imports across `frontend/libs/cpq/quotes/src/lib/quote-wizard/**`. |
| Zero subscription / contract / asset write UI (`docs/ARCHITECTURE.md:207,304`, `drg-705-wizard-state-matrix-decision-brief.md:64-65`) | **PASS** | `quote-wizard-shell.component.ts` terminates at `S6 Accept & Handoff` / `TERMINAL`; zero S7 kickoff, subscription, or asset mutation actions exist. |
| Zero backend, flag, hold, or CI edits in DRG-706 commit | **PASS** | `git diff 491d5a07..41f6eb7e --name-status` contains strictly the 16 frontend files listed in §4 (0 files under `backend/`, `scripts/`, `.github/`, `docs/`, `frontend/proxy.conf.json`, `frontend/package.json`, `frontend/package-lock.json`, or `frontend/libs/cpq/contracts/`). |

---

## 4. Landed DRG-706 File Inventory (`491d5a07..41f6eb7e` / Commit `750718fc`)

All 16 files (`+1567 / -4`) are strictly inside `W04.3` owned frontend paths:

- `M frontend/apps/crm/src/app/app.routes.ts`
- `M frontend/apps/crm/src/app/app.spec.ts`
- `M frontend/libs/cpq/quotes/src/index.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/quote-wizard-shell.component.spec.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/quote-wizard-shell.component.ts`
- `M frontend/libs/cpq/quotes/src/lib/quote-wizard/quote-wizard-state.service.ts`
- `A frontend/libs/cpq/quotes/src/lib/quote-wizard/wizard-entry-context.ts`
- `M frontend/libs/cpq/quotes/src/lib/quotes-detail/quotes-detail.component.spec.ts`
- `M frontend/libs/cpq/quotes/src/lib/quotes-detail/quotes-detail.component.ts`
- `M frontend/libs/cpq/quotes/src/lib/quotes-list/quotes-list.component.spec.ts`
- `M frontend/libs/cpq/quotes/src/lib/quotes-list/quotes-list.component.ts`
- `M frontend/libs/cpq/quotes/src/lib/quotes.routes.ts`
- `M frontend/libs/crm/deals/src/lib/deal-detail/deal-detail.component.spec.ts`
- `M frontend/libs/crm/deals/src/lib/deal-detail/deal-detail.component.ts`
- `M frontend/libs/crm/leads/src/lib/lead-detail/lead-detail.component.spec.ts`
- `M frontend/libs/crm/leads/src/lib/lead-detail/lead-detail.component.ts`

---

## 5. Non-Blocking Observations

1. **SLDS2 CSS Token Hygiene (Non-Blocking Follow-Up):** In `frontend/libs/cpq/quotes/src/lib/quote-wizard/quote-wizard-shell.component.ts:395,419,429-438`, `.refusal-banner`, `.notice-banner`, and `.wizard-step-btn.is-current` use literal color values (`#fef3c7`, `#f59e0b`, `#78350f`, `#eff6ff`, `#93c5fd`, `#1e3a8a`, `rgba(1, 118, 211, 0.08)`, `#fff`) rather than `var(--crm-*)` semantic tokens with fallbacks. This causes zero lint/build/test failures and is recorded as an optional polish item for `DRG-707` (zero code changes made in this read-only verification wave).
2. **Pre-Existing Production Build Budget Warnings:** `crm:build:production` exited `0` with pre-existing initial-bundle and component-style budget warnings in untouched components (`data-table`, `page-header`, `list-view`, `bulk-simulator`, `deal-kanban`, `quotes-detail`); `QuoteWizardShellComponent` did not trigger any component-style budget warning.
3. **Downstream Scope Boundary:** Interactive step bodies (`S1`–`S6` forms, product selection, pricing trigger, approval submission, acceptance handoff) are intentionally outside `DRG-706` and remain scoped to downstream stories `DRG-707` and `DRG-708` (`docs/plans/drg-705-wizard-state-matrix-decision-brief.md:4`).

---

## 6. Known Verification Gaps (Explicit Disclosure)

1. **Playwright / Live Browser UAT Not Executed by `scripts/ci/frontend.sh`:** `scripts/ci/frontend.sh` verifies production `build`, `lint`, `typecheck`, and Vitest unit `test` across all 21 Nx projects (`--all`). Browser UAT scripts (`frontend/e2e/uat-cdk-ux.mjs`, `frontend/e2e/uat-crm-smoke.mjs`, `frontend/e2e/uat-full.mjs`, `frontend/e2e/chaos-crm.mjs`, `frontend/e2e/uat-jev-local.mjs`) require a live running stack (`gateway-service` `:8080`, `crm-service` `:8081`, `quote-service`, and Angular `:4200`) and were **not** executed in this CI/verification wave.
2. **GitNexus Index Absent in Isolated Worktree:** `.gitnexus/` is not present inside `/home/nimo/worktrees/factory-live/open-crm-cpq/20261207-123040/w03`, so GitNexus `impact` / `detect-changes` could not be executed locally. All symbol, route, and file-ownership checks were verified directly via `git diff`, `rg`, and line-by-line file inspection on `41f6eb7e`.
