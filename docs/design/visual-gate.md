# Visual-regression gate

A deterministic screenshot check for the CRM webapp. It runs **without the backend**:
a built app is served by a small mock server with fixed data, and Playwright compares
each screen against a committed baseline PNG. It exists so that visual work (such as the
SLDS 2 / Cosmos retheme governed by [UI-CRM-SLDS-design-contract.md](UI-CRM-SLDS-design-contract.md))
produces a reviewable, pixel-level record of what changed, and so that unintended visual
changes fail loudly.

## What it covers

| Baseline name         | Route              |
| --------------------- | ------------------ |
| `dashboard`           | `/dashboard`       |
| `leads`               | `/leads`           |
| `deals`               | `/deals`           |
| `organizations`       | `/organizations`   |
| `contacts`            | `/contacts`        |
| `lead-detail`         | `/leads/1`         |
| `deal-detail`         | `/deals/1`         |
| `organization-detail` | `/organizations/1` |
| `contact-detail`      | `/contacts/1`      |
| `quotes`              | `/quotes`          |

Every screen is captured at a 1440x900 viewport (device scale 1), after network idle and
web fonts are ready, with animations, transitions and the caret disabled, the browser
clock fixed to `2026-11-20T15:00:00Z`, timezone UTC and locale `en-US`.

## Files

All under `frontend/e2e/visual/`:

- `mock-api.mjs`: static server for the built app (SPA fallback to `index.html`) plus
  `/api/*` mocks in the backend `ApiResponse` envelope (`success`, `message`, `data`,
  `pagination`, `timestamp`), so the app's `apiResponseInterceptor` behaves as with the
  real gateway. Data is fixed: 6 accounts, contacts, leads, opportunities and quotes, the
  pipeline summary, lead stats, account hierarchy; approvals, subscriptions and assets are
  empty lists. Writes (`POST`/`PUT`/...) get a 405 error envelope. Unknown `GET /api/*`
  paths get a 404 error envelope and are reported as `WARN mock-api had no handler for ...`.
- `visual.mjs`: the gate (capture, compare, update, self-test).
- `png.mjs`, `diff.mjs`: a dependency-free PNG codec and per-pixel RGBA diff
  (`pngjs`/`pixelmatch` are not installed, and the gate adds no dependencies).
- `visual.test.mjs`: unit checks (`node:test`) for the codec, diff, arguments and mock data.
- `baselines/<name>.png`: committed baselines (not created yet; see "First baselines").
- `out/`: per-run artefacts (`<name>.actual.png`, `<name>.diff.png`, `report.json`); git-ignored.

## How to run

From `frontend/`:

```bash
npm run visual:build        # nx build crm --configuration=development -> dist/apps/crm/browser
npm run visual:check        # compare every screen with baselines/; exit 1 on regression
npm run visual:update       # rewrite baselines/ from the current build
npm run visual:self-test    # unit checks only, no browser (17 tests)
npm run visual:serve        # just the mock server on :4300, to look at the app by hand
```

Options (pass after `--`, for example `npm run visual:check -- --only leads,deals`):

| Option                  | Default                     | Meaning                                         |
| ----------------------- | --------------------------- | ----------------------------------------------- |
| `--threshold <percent>` | `0.5` (or `VISUAL_THRESHOLD`) | max share of differing pixels per screen      |
| `--only <a,b>`          | all screens                 | limit to named screens                          |
| `--dist <dir>`          | `dist/apps/crm/browser`     | built app to serve                              |
| `--baselines <dir>`     | `e2e/visual/baselines`      | where baselines are read/written                |
| `--out <dir>`           | `e2e/visual/out`            | where actual/diff PNGs and `report.json` go     |
| `--port <n>`            | `0` (any free port)         | mock server port                                |

A pixel counts as different when any RGBA channel moves by more than 16/255 (absorbs
anti-aliasing noise). A screen fails when more than the threshold share of pixels differ,
or when the screenshot size changes. Diff images show the baseline faded to grey with
changed pixels in magenta.

Exit codes: `0` pass (or baselines written), `1` regression or missing baseline,
`2` harness error (no build, bad argument, browser failed to start).

### Browser

The gate uses the `playwright` package already in `node_modules`, with Chromium. If
Playwright's bundled browser is not installed, it uses `PLAYWRIGHT_CHROME` or
`CHROMIUM_PATH` when set, otherwise the first of `/usr/bin/google-chrome`,
`/usr/bin/chromium`, `/usr/bin/chromium-browser` that exists.

### Determinism and where baselines are valid

Two consecutive runs on the same machine and build produce identical pixels (verified:
0.000% on all 10 screens with `--threshold 0`). Font rasterisation differs between
operating systems, Chrome versions and installed fonts, so **baselines are only
comparable on the environment that produced them**. Generate and check them on the same
machine image (the lead's integration environment, or a pinned CI image if the gate is
later wired into CI). Do not regenerate baselines just because a run on a different OS
fails.

## Reviewing and approving baseline changes

A PR that changes how any covered screen looks must include the updated baselines:

1. Make the change, then `npm run visual:build && npm run visual:check`.
2. Inspect every `out/<name>.diff.png` and `out/<name>.actual.png`. Each changed area must
   be intended. If something changed that you did not mean to change, fix the code, not
   the baseline.
3. When every difference is intended, run `npm run visual:update` and commit the changed
   files under `frontend/e2e/visual/baselines/` in the same PR as the code change.
4. In the PR description, list the screens whose baselines changed and why, with
   before/after images (GitHub renders PNG diffs side by side, swipe and onion-skin).
5. **Owner sign-off is required.** A PR that adds or changes files under
   `frontend/e2e/visual/baselines/` must not be merged until the repository owner has
   reviewed the image diffs and explicitly approved them in the PR. Code review of the
   rest of the PR does not count as approval of the baselines.

Never raise `--threshold` to make a failing check pass; a threshold change is itself a
reviewed change to `package.json`/the docs and needs the same owner sign-off.

## First baselines

No baselines are committed yet: the SLDS 2 retheme is still being integrated. After
integration, the lead runs from `frontend/`:

```bash
npm run visual:build && npm run visual:update
```

reviews the ten PNGs against the SLDS reference (below), and commits them with owner
sign-off as described above. Until then `visual:check` reports every screen as
`missing baseline` and exits 1.

## SLDS reference artifact

The owner's SLDS 2 visual reference, `slds2-agentic-ui-reference.html`, is the target the
baselines are reviewed against. It exists only on the owner's machine; it is not in this
repository and the agents do not have it. **The owner should commit it as
`docs/design/reference/slds2-agentic-ui-reference.html`** so reviewers can compare baseline
screenshots against it. It must contain only our own approximations (no Salesforce
proprietary fonts, logos, icons or vendored SLDS CSS), consistent with the design contract.
