/**
 * UAT_ISOLATED=1 UAT_BASE_URL=http://127.0.0.1:<port> node e2e/uat-contracts.mjs
 * Only use a disposable CI database. Accepted quotes cannot be deleted. Optional
 * UAT_STORAGE_STATE supplies Playwright state for a synthetic seller. Approval tests also
 * require UAT_APPROVER_STORAGE_STATE for a different authorized reviewer in the same tenant.
 * Use --resilience-only for intercepted scenarios against just the Angular server.
 */
import { mkdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { BASE, launch } from './lib/browser.mjs';
import { createReport } from './lib/report.mjs';
import { createApi } from './lib/api.mjs';
import { runPreflight, blockedReason } from './lib/preflight.mjs';
import { newRunId } from './uat/fixtures.mjs';
import { mandatoryCompletion, requestEvidence, required } from './uat/mandatory.mjs';
import { verifyExchange } from '../scripts/contracts/runtime.mjs';
import { verifyApi } from './uat/contract-api.mjs';
import { live } from './uat/workflows/contracts.mjs';
import { resilience } from './uat/workflows/resilience.mjs';

const mockOnly = process.argv.includes('--resilience-only');
const dir = resolve(process.env.UAT_ARTIFACT_DIR || '.ci-tmp', mockOnly ? 'resilience' : 'contracts');
mkdirSync(dir, { recursive: true });
const report = createReport('results', { strict: true, dir });
const runId = newRunId();
const state = {};
const storageState = process.env.UAT_STORAGE_STATE;
let session;
let preflight = {};
const fixtureOperations = new Set();

async function check([id, gates, run], mock) {
  for (const gate of gates.split(' ').filter(Boolean)) {
    if (required.includes(gate)) {
      if (!report.entries.some((entry) => entry.id === gate && entry.status === 'PASS')) {
        return report.blocked(id, 'Prerequisite did not pass', { blockedBy: gate });
      }
    } else if (blockedReason(preflight, gate)) {
      return report.blocked(id, 'Service preflight failed', { blockedBy: gate });
    }
  }

  const context = await session.browser.newContext({
    locale: 'en-US',
    timezoneId: 'UTC',
    viewport: { width: 1440, height: 960 },
    storageState: mock ? undefined : storageState,
  });
  const page = await context.newPage();
  page.setDefaultTimeout(Number(process.env.UAT_TIMEOUT_MS) || 15000);
  const trace = [];
  const start = Date.now();
  const capture = (request, status) => {
    const event = requestEvidence(request.method(), request.url(), status);
    if (event) trace.push({ ms: Date.now() - start, ...event });
  };
  page.on('response', (response) => capture(response.request(), response.status()));
  page.on('requestfailed', (request) => capture(request, 0));
  const exchanges = [];
  const verified = new Set();
  const validate = request => exchanges.push(
    request.response().then(response => response && verifyExchange(response))
      .then(id => { if (id) verified.add(id); })
      .catch(error => error),
  );
  if (!mock) page.on('requestfinished', validate);
  let outcome = 'pass';
  let detail = '';
  let frames = [];
  try {
    fixtureOperations.clear();
    // Chromium discards response bodies on a full navigation. Finish reading
    // the write and its follow-up reads while the original document is alive.
    const reload = async () => {
      await page.waitForLoadState('networkidle');
      await Promise.all(exchanges);
      await page.reload();
    };
    await run({ api: session.api, page, preflight, runId, state, reload });
  } catch (error) {
    frames = String(error.stack).match(/[^/\s]+\.mjs:\d+:\d+/g);
    outcome = ['gap', 'blocked'].includes(error.kind) ? error.kind : 'fail';
    detail = error.status ? 'HTTP ' + error.status : String(error.message).split('\n')[0].slice(0, 180);
  } finally {
    page.off('requestfinished', validate);
    const errors = (await Promise.all(exchanges)).filter(Boolean);
    if (errors.length) {
      outcome = 'fail';
      detail = errors.map(error => error.message).join(', ').slice(0, 300);
    }
    // Playwright network archives contain credentials. Keep a sanitized event trace and source locations.
    if (outcome !== 'pass') {
      writeFileSync(resolve(dir, id + '.trace.json'), JSON.stringify({ trace, frames }, null, 2));
    }
    const screenshot = id + '.png';
    await page.screenshot({ path: resolve(dir, screenshot), timeout: 5000 });
    await context.close();
    report[outcome](id, detail, { evidence: { screenshot, requests: trace, verified: [...verified].sort(),
      fixtures: [...fixtureOperations].sort(), intercepted: mock } });
  }
}

try {
  if (
    process.env.UAT_ISOLATED !== '1' ||
    !process.env.UAT_BASE_URL ||
    !['localhost', '127.0.0.1', '[::1]'].includes(new URL(BASE).hostname)
  ) {
    throw new Error('Specify UAT_ISOLATED=1 and a disposable loopback UAT_BASE_URL');
  }
  session = await launch({ contextOptions: { storageState: mockOnly ? undefined : storageState } });
  if (!mockOnly) {
    session.api = createApi(session.page.request, { verify: verifyApi(fixtureOperations) });
    preflight = await runPreflight(session.page.request);
    for (const step of live) await check(step, false);
  }
  for (const step of resilience) await check(step, true);
} catch (error) {
  report.fail('runner', String(error.message).split('\n')[0].slice(0, 160));
} finally {
  for (const { type, id } of (await session?.api?.teardown()) ?? []) report.residue({ type, id });
  await session?.browser.close();
}
const expected = [...(mockOnly ? [] : required), ...resilience.map(([id]) => id)];
for (const id of expected) {
  if (!report.entries.some((entry) => entry.id === id)) report.blocked(id, 'Workflow did not run');
}
const mandatory = mandatoryCompletion(report.entries);
const completion = mandatoryCompletion(report.entries, expected);
const failures = report.finish({ runId, mockOnly, mandatory, completion });
process.exitCode = failures ? 1 : completion.incomplete.length ? 2 : 0;
