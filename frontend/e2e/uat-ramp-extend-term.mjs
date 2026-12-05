/**
 * DRG-635 browser UAT: "Ramp: extend saves the new term on the quote" — dated-term proof
 * for the #772 correction (DATE-1..DATE-4) against the REAL stack: CRM UI (:4200) -> gateway
 * (:8080) -> quote-service -> PostgreSQL. #772's frontend evidence used mocked HTTP and #750's
 * six browser journeys used a direct quote-service with a synthetic XSRF cookie
 * (scripts/verification/ramp-followups-browser-acceptance.mjs); this script reuses that
 * harness's selectors through the normal proxy/gateway path instead.
 *
 *   cd frontend
 *   npx playwright install chromium          # once
 *   node e2e/uat-ramp-extend-term.mjs
 *
 * Prerequisites (owner-run; see docs/plans/drg-635-browser-uat-20261202.md):
 *   - quote-service started with opencrm.pricing.ramp.enabled=true for THIS environment only.
 *     Committed config stays false (ADR-023 D-06). With the flag off the run is BLOCKED.
 *   - gateway :8080 and `npx nx serve crm` on :4200 (proxy -> gateway, committed proxy.conf.json).
 *
 * Environment (all optional):
 *   UAT_BASE_URL          CRM UI origin (default http://localhost:4200)
 *   UAT_STORAGE_STATE     Playwright storage-state file from a login, kept OUTSIDE the repo,
 *                         when the gateway requires a session. Its contents are never printed.
 *   UAT_RAMP_START_DATE   quote start date (default 2028-02-29: a leap-day anchor, so a chained
 *                         "old end + added months" implementation gives a different end date)
 *   UAT_ALLOW_WRITES=true required when UAT_BASE_URL is not localhost/127.0.0.1/[::1]
 *   UAT_KEEP_RESIDUE=1    keep the synthetic quote for inspection instead of deleting it
 *   UAT_HEADED=1, UAT_TIMEOUT_MS, CHROMIUM_PATH  as in lib/browser.mjs
 *
 * Journeys (each check logs PASS/FAIL/SKIP/BLOCKED with evidence):
 *   J1 extend 36->38 via the editor; end = start+38m-1d; hard reload keeps term and end   DATE-1, DATE-3
 *   J2 header (notes) save after J1; reload; end did not revert to the 36-month end       DATE-4
 *   J3 extend 38->40; end recomputed; header save WITHOUT reload keeps the new end        DATE-1, DATE-4, OQ-635-6
 *   J4 two contexts; A extends 40->42, stale B attempts 44 -> 409; nothing of B persists   OQ-635-5
 *   J5 unpaired extend preview leaves term/end unchanged (SKIP when the UI has no path)    OQ-635-2
 *
 * Evidence: .ci-tmp/uat-full/uat-ramp-extend-term.{json,log} and screenshots under
 * .ci-tmp/uat-full/evidence/uat-ramp-extend-term/ (frontend/.ci-tmp is gitignored).
 * Exit code: 0 all PASS (SKIP allowed), 1 any FAIL, 2 BLOCKED (stack/flag not ready).
 */
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { BASE, launch } from './lib/browser.mjs';
import { createApi } from './lib/api.mjs';
import { runPreflight } from './lib/preflight.mjs';
import { newRunId, runPrefix } from './uat/fixtures.mjs';
import {
  exitCodeFor, formatLogLine, inclusiveEndDate, normalizeDate, renderTextLog, scheduleMonths, summarize, verdictFor,
} from './lib/ramp-extend-term.mjs';

const NAME = 'uat-ramp-extend-term';
const HERE = dirname(fileURLToPath(import.meta.url));
const OUT_DIR = resolve(HERE, '..', '.ci-tmp', 'uat-full');
const SHOTS = resolve(OUT_DIR, 'evidence', NAME);
const QUOTES = '/api/v1/quotes';
const START = process.env.UAT_RAMP_START_DATE || '2028-02-29';
const TERMS = { initial: 36, j1: 38, j3: 40, j4Winner: 42, j4Loser: 44 };
const end = (months) => inclusiveEndDate(START, months);

process.on('unhandledRejection', (reason) => {
  console.error(`(ignored unhandled rejection: ${String(reason?.message ?? reason).split('\n')[0]})`);
});

const entries = [];
const record = (status, id, detail = '', evidence) => {
  const entry = { id, status, detail, ...(evidence === undefined ? {} : { evidence }) };
  entries.push(entry);
  (status === 'FAIL' ? console.error : console.log)(formatLogLine(entry));
  return entry;
};
const done = new Set();
/** Run one check; a check whose prerequisite did not PASS is BLOCKED, never silently skipped. */
async function check(id, needs, fn) {
  const missing = needs.filter((n) => !done.has(n));
  if (missing.length) return record('BLOCKED', id, `prerequisite did not pass: ${missing.join(', ')}`);
  const evidence = {};
  try {
    const detail = await fn(evidence);
    done.add(id);
    return record('PASS', id, detail ?? '', evidence);
  } catch (error) {
    if (error?.blocked) return record('BLOCKED', id, error.message, evidence);
    if (error?.skip) return record('SKIP', id, error.message, evidence);
    return record('FAIL', id, String(error?.message ?? error).split('\n')[0], evidence);
  }
}
const blocked = (message) => Object.assign(new Error(message), { blocked: true });
/** A journey the UI cannot express: SKIP with its reason, never a FAIL and never a faked PASS. */
const skipped = (message) => Object.assign(new Error(message), { skip: true });

const meta = {
  startedUtc: new Date().toISOString(), base: BASE, startDate: START, terms: TERMS,
  expectedEndDates: Object.fromEntries(Object.values(TERMS).map((m) => [m, end(m)])),
  sourceCommit: git(['rev-parse', 'HEAD']), worktreeDirty: (git(['status', '--porcelain']) ?? '').length > 0,
  stack: 'CRM UI -> gateway -> quote-service -> PostgreSQL (no mocked HTTP, no route interception)',
  knownGaps: [
    'Pricing calculation, approval routing, outbox delivery and downstream asset/subscription acceptance are not exercised.',
    'Production JWT roles/tenant isolation are only as real as the session supplied (UAT_STORAGE_STATE or dev mode).',
    'Continuation-term extension is out of scope (#772 non-scope, OQ-635-15).',
  ],
};
const http = [];
const pageErrors = [];
let browser;
let api;
let quoteId;

function git(args) {
  try { return execFileSync('git', args, { cwd: HERE, encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim(); } catch { return null; }
}

function watch(page, tag) {
  page.on('pageerror', (error) => pageErrors.push({ page: tag, message: error.message }));
  page.on('response', (response) => {
    const url = new URL(response.url());
    if (url.pathname.startsWith(QUOTES)) {
      http.push({ page: tag, method: response.request().method(), path: url.pathname, status: response.status() });
    }
  });
}

const quotePath = () => `${QUOTES}/${quoteId}`;
const getQuote = () => api.get(quotePath());
const steps = (quote) => quote?.lineItems?.[0]?.schedule?.steps ?? [];
const snapshot = (q) => ({ version: q.version, status: q.status, durationInMonths: q.durationInMonths,
  startDate: normalizeDate(q.startDate), endDate: normalizeDate(q.endDate), stepMonths: steps(q).map((s) => s.months) });

async function openQuote(page) {
  await page.goto(`${BASE}/quotes/${quoteId}`, { waitUntil: 'domcontentloaded' });
  await page.getByTestId('ramp-editor').waitFor();
  await page.waitForLoadState('networkidle').catch(() => {});
}

async function expectTermShown(page, months) {
  await page.getByText(`${months} months`, { exact: true }).first().waitFor({ timeout: 15000 });
}

/** The end date only renders in the header edit form: open Edit, read it, Cancel. */
async function headerEndDate(page) {
  const header = page.locator('cpq-quote-header-edit');
  await header.getByRole('button', { name: /Edit/ }).click();
  const value = await header.getByLabel('End date', { exact: true }).inputValue();
  await header.getByRole('button', { name: 'Cancel' }).click();
  return normalizeDate(value);
}

/** Edit and save a non-date header field (Notes); returns the PUT status and the body it sent. */
async function saveHeaderNotes(page, notes) {
  const header = page.locator('cpq-quote-header-edit');
  await header.getByRole('button', { name: /Edit/ }).click();
  await header.getByLabel('Notes', { exact: true }).fill(notes);
  const put = page.waitForResponse((r) => r.request().method() === 'PUT' && new URL(r.url()).pathname === quotePath());
  await header.getByRole('button', { name: /Save/ }).click();
  const response = await put;
  return { status: response.status(), sent: response.request().postDataJSON() };
}

/** Click Extend in the ramp editor; returns {status, body} of the real extend response. */
async function extendTo(page, months) {
  await page.getByTestId('extend-duration').fill(String(months));
  const pending = page.waitForResponse((r) => r.request().method() === 'POST' && r.url().endsWith('/ramp-schedule/extend'));
  await page.getByTestId('extend-escalator').click();
  const response = await pending;
  let body = null;
  try { body = await response.json(); } catch { /* non-JSON error body */ }
  return { status: response.status(), body, data: body?.data ?? body, sent: response.request().postDataJSON() };
}

async function shot(page, file) {
  await page.screenshot({ path: resolve(SHOTS, file), fullPage: true }).catch(() => {});
}

/** Assert the persisted quote (PostgreSQL via quote-service) holds term, end date and schedule together. */
async function assertPersisted(months, evidence, key) {
  const q = await getQuote();
  evidence[key] = snapshot(q);
  assert.equal(q.durationInMonths, months, `persisted durationInMonths ${q.durationInMonths} != ${months}`);
  assert.equal(normalizeDate(q.endDate), end(months), `persisted endDate ${q.endDate} != ${end(months)}`);
  assert.equal(scheduleMonths(steps(q)), months, `persisted schedule covers ${scheduleMonths(steps(q))} months, not ${months}`);
  return q;
}

async function main() {
  mkdirSync(SHOTS, { recursive: true });
  const runId = newRunId();
  meta.runId = runId;
  const host = new URL(BASE).hostname;
  if (!['localhost', '127.0.0.1', '[::1]'].includes(host) && process.env.UAT_ALLOW_WRITES !== 'true') {
    record('BLOCKED', 'setup.writes', `${BASE} is not local; set UAT_ALLOW_WRITES=true only for an authorized test environment`);
    return;
  }
  const storageState = process.env.UAT_STORAGE_STATE?.trim() || undefined;
  const contextOptions = { locale: 'en-US', timezoneId: 'UTC', ...(storageState ? { storageState } : {}) };
  meta.session = storageState ? 'UAT_STORAGE_STATE (contents not recorded)' : 'none (dev-mode gateway; CSRF cookie bootstrap)';

  const session = await launch({ contextOptions });
  browser = session.browser;
  const page = session.page;
  watch(page, 'A');
  api = createApi(page.request);

  meta.preflight = await runPreflight(page.request);
  if (meta.preflight.quote?.state !== 'up') {
    record('BLOCKED', 'setup.preflight', `quote-service via gateway is ${meta.preflight.quote?.state} (HTTP ${meta.preflight.quote?.status ?? '-'}); start quote-service, gateway and the CRM UI`);
    return;
  }

  // --- Fixture: a fresh synthetic dated DRAFT quote + one monthly subscription line (as #750) ---
  let lineId;
  await check('setup.fixture', [], async (ev) => {
    let quote;
    try {
      quote = await api.post(QUOTES, { name: `${runPrefix(runId)}ramp-extend-term`, customerExternalId: `SYNTHETIC-${runId}`,
        currency: 'USD', region: 'US', dealType: 'NEW', durationInMonths: TERMS.initial, startDate: START, endDate: end(TERMS.initial),
        notes: 'Synthetic DRG-635 UAT fixture; no customer data' });
    } catch (error) { throw blocked(`quote create failed: ${error.message}`); }
    quoteId = quote.id;
    api.track('quote', quote.id, `${QUOTES}/${quote.id}`);
    try {
      const line = await api.post(`${QUOTES}/${quote.id}/line-items`, { productExternalId: `SYNTHETIC-SEAT-${runId}`,
        productName: 'Synthetic ramp seats', productType: 'SAAS', lineItemType: 'SUBSCRIPTION', quantity: 2,
        unitOfMeasure: 'SEAT', listPrice: 100, billingFrequency: 'MONTHLY', notes: 'Synthetic fixture; no customer data' });
      lineId = line.id;
    } catch (error) { throw blocked(`line create failed: ${error.message}`); }
    Object.assign(meta, { quoteId, lineId });
    ev.quoteId = quoteId; ev.lineId = lineId;
    return `quote #${quoteId}, line #${lineId}, start ${START}, ${TERMS.initial} months`;
  });

  // --- Initial 36-month schedule authored through the editor (Generate + Save schedule) ---
  await check('setup.schedule-36', ['setup.fixture'], async (ev) => {
    await openQuote(page);
    await page.getByTestId('escalator-start').fill('100');
    await page.getByTestId('escalator-amount').fill('10');
    await page.getByTestId('escalator-every').fill('12');
    const expand = page.waitForResponse((r) => r.url().endsWith('/ramp-schedule/expand'));
    await page.getByTestId('expand-escalator').click();
    const expanded = await expand;
    if (!expanded.ok()) {
      const text = await expanded.text().catch(() => '');
      ev.expand = { status: expanded.status(), body: text.slice(0, 400) };
      if (/RAMP_NOT_SUPPORTED/.test(text)) {
        throw blocked('RAMP_NOT_SUPPORTED: start quote-service with opencrm.pricing.ramp.enabled=true for this environment (committed default stays false)');
      }
      throw new Error(`expand HTTP ${expanded.status()}: ${text.slice(0, 160)}`);
    }
    await page.getByTestId('period-unit-2').waitFor();
    const save = page.waitForResponse((r) => r.request().method() === 'PUT' && r.url().endsWith(`/line-items/${lineId}`));
    await page.getByTestId('save-schedule').click();
    const saved = await save;
    assert.ok(saved.ok(), `Save schedule HTTP ${saved.status()}`);
    await page.reload();
    await page.getByTestId('ramp-editor').waitFor();
    await expectTermShown(page, TERMS.initial);
    await assertPersisted(TERMS.initial, ev, 'persisted');
    await shot(page, '00-schedule-36.png');
    return `36-month schedule saved; end ${end(TERMS.initial)}`;
  });

  // --- J1: extend 36 -> 38; end = start + 38 months - 1 day; hard reload keeps both (DATE-1, DATE-3) ---
  await check('J1.extend-36-to-38', ['setup.schedule-36'], async (ev) => {
    const r = await extendTo(page, TERMS.j1);
    ev.request = r.sent; ev.response = { status: r.status, durationInMonths: r.data?.durationInMonths, endDate: r.data?.endDate, quoteVersion: r.data?.quoteVersion };
    assert.equal(r.status, 200, `extend HTTP ${r.status}: ${JSON.stringify(r.body)?.slice(0, 200)}`);
    assert.ok(r.sent?.lineItemId != null && r.sent?.expectedQuoteVersion != null, 'editor did not send the paired lineItemId + expectedQuoteVersion (atomic save)');
    assert.equal(r.data?.durationInMonths, TERMS.j1);
    assert.equal(normalizeDate(r.data?.endDate), end(TERMS.j1), `response endDate ${r.data?.endDate} != ${end(TERMS.j1)}`);
    await expectTermShown(page, TERMS.j1);
    await assertPersisted(TERMS.j1, ev, 'persistedBeforeReload');
    return `response + DB end ${end(TERMS.j1)} (36-month end was ${end(TERMS.initial)})`;
  });
  await check('J1.hard-reload-persists', ['J1.extend-36-to-38'], async (ev) => {
    await page.reload();
    await page.getByTestId('ramp-editor').waitFor();
    await expectTermShown(page, TERMS.j1);
    ev.uiEndDate = await headerEndDate(page);
    assert.equal(ev.uiEndDate, end(TERMS.j1), `UI End date ${ev.uiEndDate} != ${end(TERMS.j1)}`);
    await assertPersisted(TERMS.j1, ev, 'persisted');
    await shot(page, '01-j1-extended-38-reload.png');
    return `after reload: 38 months, End date ${ev.uiEndDate}`;
  });

  // --- J2: non-date header save after J1; reload; end must not revert to the 36-month end (DATE-4) ---
  await check('J2.header-save-keeps-end', ['J1.hard-reload-persists'], async (ev) => {
    const r = await saveHeaderNotes(page, `${runPrefix(runId)}J2 header edit`);
    ev.put = r;
    assert.ok(r.status >= 200 && r.status < 300, `header PUT HTTP ${r.status}`);
    assert.notEqual(normalizeDate(r.sent?.endDate), end(TERMS.initial), 'header save sent the stale 36-month end date');
    await page.reload();
    await page.getByTestId('ramp-editor').waitFor();
    await expectTermShown(page, TERMS.j1);
    ev.uiEndDate = await headerEndDate(page);
    assert.equal(ev.uiEndDate, end(TERMS.j1), `UI End date ${ev.uiEndDate} reverted (expected ${end(TERMS.j1)})`);
    const q = await assertPersisted(TERMS.j1, ev, 'persisted');
    assert.notEqual(normalizeDate(q.endDate), end(TERMS.initial));
    await shot(page, '02-j2-header-save-reload.png');
    return `PUT sent endDate ${r.sent?.endDate ?? '(omitted)'}; after reload end ${ev.uiEndDate}, not ${end(TERMS.initial)}`;
  });

  // --- J3: extend 38 -> 40 (repeated extension, DATE-1); then header save with NO reload (DATE-4 / OQ-635-6) ---
  await check('J3.extend-38-to-40', ['J2.header-save-keeps-end'], async (ev) => {
    const r = await extendTo(page, TERMS.j3);
    ev.request = r.sent; ev.response = { status: r.status, durationInMonths: r.data?.durationInMonths, endDate: r.data?.endDate, quoteVersion: r.data?.quoteVersion };
    assert.equal(r.status, 200, `extend HTTP ${r.status}: ${JSON.stringify(r.body)?.slice(0, 200)}`);
    assert.equal(r.data?.durationInMonths, TERMS.j3);
    assert.equal(normalizeDate(r.data?.endDate), end(TERMS.j3), `response endDate ${r.data?.endDate} != ${end(TERMS.j3)}`);
    await expectTermShown(page, TERMS.j3);
    await assertPersisted(TERMS.j3, ev, 'persisted');
    return `end recomputed from the original start: ${end(TERMS.j3)}`;
  });
  await check('J3.header-save-without-reload', ['J3.extend-38-to-40'], async (ev) => {
    ev.uiEndDateBeforeSave = await headerEndDate(page);
    assert.equal(ev.uiEndDateBeforeSave, end(TERMS.j3), `editor state End date ${ev.uiEndDateBeforeSave} != response end ${end(TERMS.j3)} (DATE-4)`);
    const r = await saveHeaderNotes(page, `${runPrefix(runId)}J3 header edit without reload`);
    ev.put = r;
    assert.ok(r.status >= 200 && r.status < 300, `header PUT HTTP ${r.status}`);
    const sent = normalizeDate(r.sent?.endDate);
    assert.ok(sent === null || sent === end(TERMS.j3), `header save sent stale endDate ${sent}`);
    await page.reload();
    await page.getByTestId('ramp-editor').waitFor();
    await expectTermShown(page, TERMS.j3);
    await assertPersisted(TERMS.j3, ev, 'persisted');
    await shot(page, '03-j3-extended-40-header-save.png');
    return `no-reload header PUT sent endDate ${r.sent?.endDate ?? '(omitted)'}; persisted end ${end(TERMS.j3)}`;
  });

  // --- J4: stale version across two browser contexts -> 409; nothing from the loser persists (OQ-635-5) ---
  await check('J4.stale-version-409', ['J3.header-save-without-reload'], async (ev) => {
    const contextB = await browser.newContext({ viewport: { width: 1400, height: 900 }, ...contextOptions });
    try {
      const pageB = await contextB.newPage();
      pageB.setDefaultTimeout(Number(process.env.UAT_TIMEOUT_MS) || 30000);
      watch(pageB, 'B');
      await openQuote(pageB);
      await expectTermShown(pageB, TERMS.j3);
      const before = snapshot(await getQuote());
      ev.before = before;

      const winner = await extendTo(page, TERMS.j4Winner);
      ev.winner = { status: winner.status, durationInMonths: winner.data?.durationInMonths, endDate: winner.data?.endDate, quoteVersion: winner.data?.quoteVersion };
      assert.equal(winner.status, 200, `winner extend HTTP ${winner.status}`);

      const loser = await extendTo(pageB, TERMS.j4Loser);
      ev.loser = { status: loser.status, sentExpectedVersion: loser.sent?.expectedQuoteVersion, body: JSON.stringify(loser.body)?.slice(0, 300) };
      assert.equal(loser.status, 409, `stale extend returned HTTP ${loser.status}, expected 409`);
      const conflict = pageB.getByTestId('ramp-editor').getByRole('alert').filter({ hasText: /QUOTE_VERSION_CONFLICT/ }).first();
      await conflict.waitFor({ timeout: 10000 });
      ev.alert = (await conflict.innerText()).replace(/\s+/g, ' ').slice(0, 200);
      await shot(pageB, '04-j4-loser-409.png');

      const q = await assertPersisted(TERMS.j4Winner, ev, 'persisted');
      assert.ok(q.version > before.version, 'winner did not advance the quote version');
      assert.notEqual(normalizeDate(q.endDate), end(TERMS.j4Loser));

      await pageB.reload();
      await pageB.getByTestId('ramp-editor').waitFor();
      await expectTermShown(pageB, TERMS.j4Winner);
      assert.equal(await pageB.getByText(`${TERMS.j4Loser} months`, { exact: true }).count(), 0, 'loser term visible after reload');
      ev.uiEndDateB = await headerEndDate(pageB);
      assert.equal(ev.uiEndDateB, end(TERMS.j4Winner), `context B End date after reload ${ev.uiEndDateB}`);
      await shot(pageB, '05-j4-loser-reload.png');
      return `winner ${TERMS.j4Winner} months/${end(TERMS.j4Winner)} persisted; loser ${TERMS.j4Loser} got 409 (${ev.alert}) and left nothing`;
    } finally {
      await contextB.close().catch(() => {});
    }
  });

  // --- J5: unpaired preview leaves the stored term unchanged (OQ-635-2) ---
  await check('J5.ui-preview-only', ['setup.schedule-36'], async (ev) => {
    await openQuote(page);
    const hint = (await page.locator('#escalator-hint').innerText()).replace(/\s+/g, ' ');
    ev.hint = hint;
    if (!/Extend previews the additional periods/.test(hint)) {
      const reason = 'UI has no preview-only extend: quotes-detail binds [quoteVersion]="quote.version", so every Extend click sends lineItemId + expectedQuoteVersion and saves '
        + `(editor hint: "${hint.match(/Extend [^.]*\./)?.[0] ?? '?'}"). "Generate periods" is a schedule preview, not an extend preview.`;
      throw skipped(reason);
    }
    const before = snapshot(await getQuote());
    const target = before.durationInMonths + 2;
    const r = await extendTo(page, target);
    ev.response = { status: r.status, sent: r.sent };
    assert.equal(r.status, 200);
    await page.reload();
    await page.getByTestId('ramp-editor').waitFor();
    const after = snapshot(await getQuote());
    ev.before = before; ev.after = after;
    assert.deepEqual(after, before, 'preview changed the stored quote');
    return 'preview did not change term/end/schedule after reload';
  });
  await check('J5.api-unpaired-preview', ['J4.stale-version-409'], async (ev) => {
    // API-level (not a browser journey): the landed unpaired-preview contract through the gateway.
    const before = await getQuote();
    const schedule = before.lineItems?.[0]?.schedule;
    assert.ok(schedule?.steps?.length && schedule?.escalator, 'no stored schedule to preview from');
    const preview = await api.post(`${quotePath()}/ramp-schedule/extend`,
      { steps: schedule.steps, escalator: schedule.escalator, durationInMonths: before.durationInMonths + 2 });
    ev.previewResponse = { durationInMonths: preview?.durationInMonths, quoteVersion: preview?.quoteVersion, endDate: preview?.endDate, stepMonths: (preview?.steps ?? []).map((s) => s.months) };
    const after = await getQuote();
    ev.before = snapshot(before); ev.after = snapshot(after);
    assert.deepEqual(ev.after, ev.before, 'unpaired extend changed the stored quote');
    return `API preview to ${before.durationInMonths + 2} months left term ${after.durationInMonths}/end ${normalizeDate(after.endDate)}/version ${after.version} unchanged`;
  });
}

let fatal;
try {
  await main();
} catch (error) {
  fatal = String(error?.stack ?? error);
  record('FAIL', 'fatal', String(error?.message ?? error).split('\n')[0]);
} finally {
  if (api && process.env.UAT_KEEP_RESIDUE !== '1') {
    const residue = await api.teardown().catch((e) => [{ reason: e.message }]);
    meta.residue = residue;
    if (residue.length) record('INFO', 'teardown', `could not delete: ${residue.map((r) => `${r.type ?? '?'} ${r.id ?? ''} ${r.reason ?? ''}`).join('; ')}`);
  } else if (quoteId) {
    meta.residue = [{ type: 'quote', id: quoteId, reason: 'UAT_KEEP_RESIDUE=1' }];
  }
  if (browser) await browser.close().catch(() => {});
  const summary = summarize(entries);
  const document = { name: NAME, verdict: verdictFor(entries), exitCode: exitCodeFor(entries), ...meta,
    finishedUtc: new Date().toISOString(), summary, passed: summary.PASS, failed: summary.FAIL,
    entries, pageErrors, http, ...(fatal ? { fatal } : {}) };
  mkdirSync(OUT_DIR, { recursive: true });
  writeFileSync(resolve(OUT_DIR, `${NAME}.json`), JSON.stringify(document, null, 2));
  writeFileSync(resolve(OUT_DIR, `${NAME}.log`), renderTextLog({ name: NAME, entries,
    meta: { verdict: document.verdict, base: BASE, startDate: START, quoteId: quoteId ?? null, sourceCommit: meta.sourceCommit, startedUtc: meta.startedUtc } }));
  console.log(`\n${document.verdict} — ${Object.entries(summary).map(([k, v]) => `${k} ${v}`).join(' · ')} — evidence ${resolve(OUT_DIR, NAME)}.{json,log}`);
  process.exitCode = document.exitCode;
}
