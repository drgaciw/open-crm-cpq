# DRG-752 — Phase 4 Quote Detail & Jev Advisory Panel Playwright Verification Report

- **Date:** 2026-12-08
- **Base Integration SHA:** `82800db8` (`factory/20261207-123040/integration`, post-Wave 13 merge)
- **Governance:** `DEC-018` / Loop 1 / Wave 14 Task `W14.3`
- **Playwright Harness:** `frontend/e2e/uat-drg-752-phase4-jev.mjs` (uses shared `launch` from `frontend/e2e/lib/browser.mjs:33-51`)
- **Browser Executed:** Real cached Playwright Chromium **`159.0.8154.6`** (headless, viewport `1400x900`)
- **Isolated Angular Dev Server:** `http://127.0.0.1:4217` (`CI=true NX_DAEMON=false NX_TUI=false npx nx serve crm --host=127.0.0.1 --port=4217 </dev/null`, booted in 6s and cleanly terminated via process-group trap on exit)

---

## 1. Executive Verdict & Strict Proof-Mode Separation

| Proof Mode | Command | Exit Code | Verdict |
|---|---|---|---|
| **CLI Usage (`--help`)** | `node frontend/e2e/uat-drg-752-phase4-jev.mjs --help` | `0` | **PASS** |
| **`MOCKED_TRANSPORT_PROOF` (`--mode=mock`)** | `node frontend/e2e/uat-drg-752-phase4-jev.mjs --mode=mock --port=4217` | `0` | **PASS (6/6 journeys, 0 `pageerror`, 0 console errors)** |
| **`LIVE_SERVICE_PROOF` (`--mode=live`)** | `node frontend/e2e/uat-drg-752-phase4-jev.mjs --mode=live --port=4217` | `1` *(expected fail-closed)* | **`LIVE_SERVICE_PROOF: BLOCKED/FAIL` (`liveStackAvailable: false`, HTTP `502` on all 3 gateway probes, `mocksInstalled: 0`)** |

**Honest Disposition (per `DEC-018` & `AGENTS.md`):**
- All Phase 3 absent/disabled/Quote `DRAFT` agent panel states, Phase 4 Quote detail tabs/highlights/bulk-select/dirty-edit Submit gate/toasts/`503` labelled error banner+Retry, Catalog `"New Product"` create+reload search persistence, and `"Opportunities"` navigation copy are **verified in real Chromium (`159.0.8154.6`) under `MOCKED_TRANSPORT_PROOF`**.
- **Live-stack `LIVE_SERVICE_PROOF` (`--mode=live` and live `frontend/e2e/uat-jev-local.mjs`) remains honestly PENDING** because `gateway-service` (`:8080`), `quote-service`, and `product-service` are not booted on this host, and `127.0.0.1:8081` is occupied by an external process that **`AGENTS.md` strictly forbids stopping, killing, or restarting**.
- Consequently, the Phase 4 live browser UAT checkbox in `docs/design/UI-CRM-SLDS-design-contract.md:524` remains **unchecked (`[ ]`)**, and `LIVE_SERVICE_PROOF` is never conflated with `MOCKED_TRANSPORT_PROOF` or HTTP `502`/`503` fallbacks.

---

## 2. `--mode=mock` (`MOCKED_TRANSPORT_PROOF`) Journey Pass Table

Executed against `http://127.0.0.1:4217` on real Chromium `159.0.8154.6` (`pageErrors: []`, `consoleErrors: []`, `XSRF-TOKEN` cookie seeded):

| Journey | Scope Verified | Status | Duration | Verified Implementation Citations (`82800db8`) |
|---|---|---|---|---|
| **`P4-1`** | Quote Detail (`/quotes/101`): `PageHeaderComponent` `.page-header-highlights` renders Status (`DRAFT`), Total (`$14,400`), ARR (`$14,400`); switching Material tabs `Lines` -> `Pricing` -> `Documents` (`Q-2026-0101-Proposal.pdf`) -> `Lines` renders scoped content cleanly. | **PASS** | `572 ms` | `frontend/libs/cpq/quotes/src/lib/quotes-detail/quotes-detail.component.ts:137-143,322-365,456-778`; `frontend/libs/cpq/quotes/src/lib/quote-documents-panel/quote-documents-panel.component.ts:231-234` |
| **`P4-2`** | `[data-testid="quote-lines-table"]` per-row (`1 selected`) and select-all (`2 selected`) checkboxes + `"Remove selected"` (`POST /api/v1/quotes/101/line-items/bulk-remove` for line `202`); opening inline `Edit` and clearing `Qty` disables both `Save` and header `Submit`; restoring `Qty=12` and saving (`PUT /api/v1/quotes/101/line-items/201`) re-enables `Submit`. | **PASS** | `404 ms` | `frontend/libs/cpq/quotes/src/lib/quotes-detail/quotes-detail.component.ts:467-631,1121,1174-1192,1602-1648,1762-1797`; `frontend/libs/cpq/quotes/src/lib/quote.service.ts:23-26,245-264` |
| **`P4-3`** | `Calculate` (`'Pricing recalculated.'`), `Submit` (`'Quote submitted for review.'`), and `Send` on `APPROVED` `/quotes/102` (`'Quote sent to customer.'`) emit `.mat-mdc-snack-bar-container` toasts via `NotificationService`; HTTP `503` on `/quotes/103` renders `.error-banner[role="alert"]` with `"Retry"` (no silent empty state) and Retry recovers `Q-2026-0103`. | **PASS** | `2288 ms` | `frontend/libs/cpq/quotes/src/lib/quotes-detail/quotes-detail.component.ts:129-135,1220-1226,1321-1343,1384-1390`; `frontend/libs/shared/data-access/src/lib/notification.service.ts:31-100`; `frontend/libs/shared/data-access/src/lib/error.interceptor.ts:25-85` |
| **`P3-1`** | `[data-testid="agent-panel"]` states across 5 surfaces: Quote `DRAFT` (`/quotes/103`) expands/collapses (`aria-expanded` `true`->`false`->`true`), tools slot `"Suggest approval tier (advisory)"` fetches `SALES_VP` (`0.84`), renders `[data-testid="advisory-chip"]` & `Accept` records `[data-testid="advisory-recorded"]` with **0 auto-submit calls**; Lead detail (`/leads/201`) present & collapsible; Opportunity/Deal detail (`/deals/301`) labelled `disabled` (`"AI advice is not turned on for this area."`) + `[data-testid="advisory-chip-off"]`; **absent** (`count === 0`) verified on Contact detail (`/contacts/401`) and `SENT` Quote (`/quotes/102`). | **PASS** | `2470 ms` | `frontend/libs/shared/ui/src/lib/agent-panel/agent-panel.component.ts:40-105,223-264`; `frontend/libs/cpq/quotes/src/lib/quotes-detail/quotes-detail.component.ts:378-413,1228-1277`; `frontend/libs/crm/leads/src/lib/lead-detail/lead-detail.component.ts:223-240`; `frontend/libs/crm/deals/src/lib/deal-detail/deal-detail.component.ts:125-128,144`; `frontend/libs/crm/contacts/src/lib/contact-detail/contact-detail.component.ts:1-60` |
| **`JEV-1`** | `/catalog` `"New Product"` Signal Form dialog creates synthetic SKU `UAT-DRG752-001` (`POST /api/v1/products`, toast `'Product created'`, routes to `/catalog/:id`); full reload of `/catalog` + search input triggers `GET /api/v1/products/search?q=UAT-DRG752-001` and renders persisted row in `[data-testid="data-table"]`. | **PASS** | `2724 ms` | `frontend/libs/cpq/catalog/src/lib/catalog-list/catalog-list.component.ts:80-97,326-332,368-374`; `frontend/libs/cpq/catalog/src/lib/product-create-dialog/product-create-dialog.component.ts:83-170,280-303`; `frontend/libs/cpq/catalog/src/lib/product.service.ts:53-163` |
| **`COPY-1`** | Primary navigation tab `[data-testid="nav-opportunities"]` renders `"Opportunities"` (zero `"Deals"` copy in nav tabs). | **PASS** | `2 ms` | `frontend/apps/crm/src/app/layout/nav-items.ts:57-64`; `frontend/apps/crm/src/app/layout/nav-tabs.component.ts:30-40` |

---

## 3. `--mode=live` (`LIVE_SERVICE_PROOF`) Fail-Closed Output

Zero `page.route` mocks were installed (`mocksInstalled: 0`). Against `http://127.0.0.1:4217` (which proxies `/api` to `http://localhost:8080` per committed `frontend/proxy.conf.json:1-9`), all 3 gateway probes returned HTTP `502` and the script **failed closed with exit code `1`**:

| Endpoint Probed | HTTP Status | `liveReady` | `failClosedReason` |
|---|---|---|---|
| `/api/v1/quotes?page=0&size=1` | `502` | `false` | `UPSTREAM_UNAVAILABLE_HTTP_502` |
| `/api/v1/products?page=0&size=1` | `502` | `false` | `UPSTREAM_UNAVAILABLE_HTTP_502` |
| `/api/v1/leads?page=0&size=1` | `502` | `false` | `UPSTREAM_UNAVAILABLE_HTTP_502` |

---

## 4. Standing `opencrm.jev.*` Default-Off Verification (`82800db8`)

Verified read-only across `backend/` that **every** `opencrm.jev.*.enabled` flag remains `false` and transport defaults to `noop`:

- `backend/libs/jev-decision/src/main/java/com/opencrm/jev/JevProperties.java:13,17,20,23,48-54` (`enabled = false`, `transport = "noop"`, all `UseCase.enabled = false`).
- `backend/services/crm-service/src/main/java/com/opencrm/crm/lead/scoring/LeadScoreAdvisor.java:52` (`@Value("${opencrm.jev.lead-score.enabled:false}")`).
- `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/suggestion/ApprovalTierSuggestionService.java:60` (`@Value("${opencrm.jev.quote-tier-suggestion.enabled:false}")`).
- `backend/services/quote-service/src/main/java/com/opencrm/quote/approval/suggestion/ApprovalTierShadowReconciler.java:36` (`@Value("${opencrm.jev.quote-tier-suggestion.enabled:false}")`).
- `backend/services/approval-routing/src/main/java/com/opencrm/approval/event/shadow/DiscountTierShadowService.java:39` (`@Value("${opencrm.jev.discount-tier-shadow.enabled:false}")`).
- `backend/services/crm-service/src/main/resources/application.yml:109-127` (`enabled: ${JEV_ENABLED:false}`, `transport: ${JEV_TRANSPORT:noop}`, `lead-score.enabled: false`, `duplicate-hints.enabled: false`).
- `backend/services/quote-service/src/main/resources/application.yml:107-119` (`enabled: ${JEV_ENABLED:false}`, `transport: ${JEV_TRANSPORT:noop}`, `quote-tier-suggestion.enabled: false`).
- `backend/services/approval-routing/src/main/resources/application.yml:72-84` (`enabled: ${JEV_ENABLED:false}`, `transport: ${JEV_TRANSPORT:noop}`, `discount-tier-shadow.enabled: false`).

---

## 5. Host Non-Interference & Clean Teardown Verification

- **Pre-run port check (`ss -tln`):** `127.0.0.1:8081` listening (external server — untouched); `:4217` and `:4200` free.
- **Post-exit port check (`ss -tln | grep -E ':4217|:8081'`):** `:4217` cleanly freed (`0` listeners on `4217`); `127.0.0.1:8081` continuously listening and completely undisturbed (`LISTEN 0 5 127.0.0.1:8081 0.0.0.0:*`).
- **Protected files untouched:** zero edits to `frontend/libs/**`, `frontend/apps/**`, `frontend/proxy.conf.json`, `frontend/package*.json`, `backend/**`, or CI/deploy files.
- **GitNexus disclosure:** `.gitnexus/` is absent in this isolated Factory-Live worktree; static inspection, real Chromium execution, and programmatic citation verification substituted.
