# DRG-635 browser UAT — dated ramp extension on the live stack

**Date:** 2026-12-02. **Story:** DRG-635 "Ramp: extend saves the new term on the quote" (Linear: In Review; this
file does not change it). **Script:** `frontend/e2e/uat-ramp-extend-term.mjs`. **Helpers:**
`frontend/e2e/lib/ramp-extend-term.mjs` (+ `ramp-extend-term.test.mjs`).

## Why this exists

The owner delegated the DRG-635 close-out choices to the Decision model (2026-12-02 9:31 PM CT) and said "Proceed with the
implementation" (9:35 PM CT). Under Decision C-3, the #772 dated-term correction (DATE-1..DATE-4 in
[ramp-extension-dated-term-review-20261101.md](ramp-extension-dated-term-review-20261101.md)) needs real-browser
proof before the formal CPQ Decision re-score (OQ-635-1 / OQ-635-11). That proof must run against a real quote-service and
PostgreSQL. #772's frontend evidence used mocked HTTP. #750's six journeys
(`scripts/verification/ramp-followups-browser-acceptance.mjs`) called a direct quote-service on `:18484` with a
synthetic XSRF cookie. Neither went through the gateway.

This script goes through the normal path: CRM UI `:4200` → committed `proxy.conf.json` → gateway `:8080` →
quote-service → PostgreSQL. It uses no mocked HTTP and no route interception. It reuses #750's editor selectors
(`ramp-editor`, `escalator-*`, `expand-escalator`, `save-schedule`, `extend-duration`, `extend-escalator`,
`period-unit-N`). It also reuses the e2e harness: `lib/browser.mjs`, `lib/api.mjs` (CSRF), `lib/preflight.mjs` and
`uat/fixtures.mjs` run ids.

**The session that wrote this script could not run it.** That environment had no Java 25 and no Docker, so it had no stack.
No journey has passed yet. Only `node --check` and the helper unit tests were run there.

## Journeys and what they prove

| Check id | Journey | Acceptance |
|---|---|---|
| `setup.fixture`, `setup.schedule-36` | API creates a synthetic DRAFT quote with start `2028-02-29`, 36 months, its inclusive end date, and one monthly SaaS seat line. The editor then generates and saves a 36-month 12/12/12 schedule, and a reload confirms it | Fixture |
| `J1.extend-36-to-38` | The editor extends to 38. The request carries the pair (`lineItemId` and `expectedQuoteVersion`). The response and the DB show 38 months, end `2031-04-28` (= start + 38 months − 1 day), and a schedule covering 38 months | DATE-1, DATE-3, OQ-635-2/3 |
| `J1.hard-reload-persists` | After a hard reload, the UI shows "38 months" and the header End date is `2031-04-28`. The DB agrees | DATE-3 |
| `J2.header-save-keeps-end` | Edit and save Notes, a non-date field. The PUT must not send the 36-month end `2031-02-27`. After a reload, the end date is still `2031-04-28` | DATE-4 |
| `J3.extend-38-to-40` | A second extension, to 40, recomputes the end date from the original start: `2031-06-28` | DATE-1 (repeated) |
| `J3.header-save-without-reload` | With no reload, the header form already shows `2031-06-28`. A Notes save sends that date or none. After a reload, the DB still has 40 months and `2031-06-28` | DATE-4, OQ-635-6 |
| `J4.stale-version-409` | Context B opens the quote. Context A extends to 42. Stale B tries 44 and gets HTTP 409 with a `QUOTE_VERSION_CONFLICT` alert. The DB and B's reloaded page show 42 months / `2031-08-28`; nothing from the 44-month attempt appears | OQ-635-5 |
| `J5.ui-preview-only` | **Expected SKIP.** `quotes-detail` binds `[quoteVersion]="quote.version"`, so every Extend click sends the pair and saves. The editor has an unpaired-preview branch, but this page never reaches it. The script reads the editor hint and runs the journey only if the hint says "Extend previews the additional periods." | OQ-635-2 |
| `J5.api-unpaired-preview` | API level, not a browser journey: an unpaired `POST …/ramp-schedule/extend` through the gateway leaves the term, end date, version and schedule unchanged | OQ-635-2 |

The start date is a leap day on purpose. A chained implementation, "old end + added months", gives `2031-04-27` for
38 months instead of `2031-04-28`, so J1 tells the two apart. The month-end clamp and leap-day arithmetic follow
`java.time.LocalDate.plusMonths(n).minusDays(1)` and are unit-tested in `ramp-extend-term.test.mjs`. Override the start
date with `UAT_RAMP_START_DATE=YYYY-MM-DD`.

A check whose prerequisite did not pass is recorded as BLOCKED, never skipped silently. If J1 fails, J2–J4 are BLOCKED.

## How the owner runs it

1. **Stack.** Run Postgres and Redis, then quote-service (`:8084`), pricing-service, gateway (`:8080`) and the CRM UI
   (`cd frontend && npx nx serve crm --port=4200 < /dev/null`). `scripts/dev/dev-stack.sh start` covers the backend
   services. The committed `frontend/proxy.conf.json` must keep targeting the gateway.
2. **Ramp flag: the owner decides per environment.** `opencrm.pricing.ramp.enabled` defaults to **false** in committed
   config (ADR-023 D-06, Ramp hold, OQ-635-8). This script and PR do not change that. With the flag off, the first Generate
   returns `RAMP_NOT_SUPPORTED`, and the run reports `setup.schedule-36` BLOCKED and exits 2. To run the journeys in a
   **local or test environment the owner chooses**, start quote-service with a runtime-only override:
   `OPENCRM_PRICING_RAMP_ENABLED=true` in the launching shell (Spring relaxed binding), or
   `--opencrm.pricing.ramp.enabled=true`. Do not edit `application.yml`. These journeys do not call pricing-service's own
   ramp flag; Calculate is out of scope.
3. **Browser.** Once per machine, run `cd frontend && npm ci --legacy-peer-deps && npx playwright install chromium`.
4. **Run.**

   ```sh
   cd frontend
   node e2e/uat-ramp-extend-term.mjs
   ```

   Optional environment variables:
   - `UAT_BASE_URL`: default `http://localhost:4200`.
   - `UAT_STORAGE_STATE=/private/path/state.json`: a Playwright storage state exported from a real login, kept outside
     the repo, for a gateway that requires a session. Its contents are never logged.
   - `UAT_ALLOW_WRITES=true`: required for any non-loopback host.
   - `UAT_KEEP_RESIDUE=1`: keep the synthetic quote for inspection. By default the run deletes it.
   - `UAT_HEADED=1`, `UAT_TIMEOUT_MS`, `CHROMIUM_PATH`: as in `lib/browser.mjs`.

   Without `UAT_STORAGE_STATE`, the run uses dev-mode gateway auth with the normal `/api/v1/csrf` cookie, as
   `uat-crm-smoke.mjs` and `uat-full.mjs` do.
5. **Exit code.** `0` means every check passed; J5's UI SKIP is allowed. `1` means at least one check failed. `2` means the run
   was blocked: the stack was down, the flag was off, or there was no PASS at all.

## Evidence the CPQ Decision re-score needs

Evidence is written to `frontend/.ci-tmp/uat-full/`, which is gitignored, next to the other UAT evidence:

- `uat-ramp-extend-term.json` contains the verdict, `exitCode`, `sourceCommit`, `worktreeDirty`, base URL, run id,
  quote and line ids, the expected end dates, the preflight state of each backend, and one entry per check. Each entry has
  persisted snapshots (`version`, `status`, `durationInMonths`, `startDate`, `endDate`, `stepMonths`), the extend
  request and response, the header PUT body, and the conflict alert text. The file also holds every `/api/v1/quotes` HTTP
  status per page and any page errors.
- `uat-ramp-extend-term.log` has one `STATUS  id — detail` line per check and a final `verdict …` line.
- `evidence/uat-ramp-extend-term/*.png` holds screenshots after setup, J1, J2, J3, J4 (loser 409) and J4 (loser reload).

For a PASS claim, the PR or Linear comment should cite:

1. A clean checkout at the exact head being scored (`worktreeDirty: false`), and the `sourceCommit` from the JSON.
2. `verdict: PASS`, with J1–J4 PASS, `J5.ui-preview-only` SKIP with its reason, and `J5.api-unpaired-preview` PASS.
3. The preflight lines showing quote-service `up` through the gateway, and how the ramp flag was enabled for that run,
   with the environment named.
4. No `pageErrors`, and no quote API status ≥ 400 other than J4's single 409.
5. Known gaps, stated plainly. The run does not cover pricing Calculate, approval routing, outbox delivery, downstream
   asset or subscription acceptance, production JWT roles or tenant isolation (unless a real login was supplied), or
   continuation-term extension (OQ-635-15, out of scope). DRG-716 (P04 audit) stays separate.

Local evidence files are not published CI artifacts. Attach them or quote them with the commit they ran on.

## What this does not do

It changes no product code, committed config, `proxy.conf.json`, flags or CI workflows. The browser script is not wired
into CI, like the other browser UAT scripts. The helper test is picked up by the existing `npm run e2e:test` glob. It
adopts no OQ-635-* row, closes no Linear issue, and does not authorize turning the ramp flag on in any shared environment.
