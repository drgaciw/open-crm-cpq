/**
 * Pricing simulator — one page, one reactive form, one result card.
 * Source: frontend/libs/cpq/pricing-simulator/src/lib/simulator-page/simulator-page.component.ts
 *
 * Both single actions live outside the form, in the page header.
 */
import assert from 'node:assert/strict';
import { DEFAULT_LINE_TYPE, SIMULATE_ENDPOINT, EXECUTE_ENDPOINT, syntheticSimulateResult } from './simulator-acceptance.mjs';
import { validateSpec } from '../contract.mjs';

const opts = (values) => values.map((v) => ({ label: v, value: v }));
const labelled = (labels) => Object.entries(labels).map(([value, label]) => ({ label, value }));
/** shared-models CUSTOMER_REGION_LABELS and SUBSCRIPTION_TYPE_LABELS (DRG-760). */
const REGION_LABELS = { NA: 'North America', EMEA: 'EMEA', APAC: 'APAC', LATAM: 'LATAM' };
const SUBSCRIPTION_TYPE_LABELS = { NEW: 'New', AMENDMENT: 'Amendment', RENEWAL: 'Renewal' };

export const DEFAULTS = {
  customerExternalId: '',
  productExternalId: '',
  quantity: 5,
  region: 'NA',
  currency: 'USD',
  durationInMonths: 12,
  subscriptionType: 'NEW',
};

export const page = validateSpec({
  id: 'simulator',
  path: '/pricing/simulator',
  heading: 'Pricing Simulator',
  subtitle: 'What-if sandbox — POST /api/v1/pricing/simulate does not persist. Bulk uses POST /api/v1/pricing/simulate/bulk.',
  backend: 'pricingExecute',
  sidebar: 'Pricing Simulator',
  actions: [{ name: 'Simulate', in: 'header' }, { name: 'Audited execute', in: 'header' }],
  cards: [
    {
      title: 'Pricing context',
      labels: ['Customer external ID', 'Product external ID', 'Quantity', 'List price override', 'Region',
        'Currency', 'Term (months)', 'Subscription type'],
    },
    { title: 'Result', labels: ['PricingResult from the last run'] },
  ],
  forms: [{
    id: 'context',
    scope: { kind: 'card', title: 'Pricing context' },
    flavor: 'reactive',
    open: { path: '/pricing/simulator' },
    fields: [
      { label: 'Customer external ID', kind: 'input', required: true, default: DEFAULTS.customerExternalId },
      { label: 'Product external ID', kind: 'input', required: true, default: DEFAULTS.productExternalId },
      { label: 'Quantity', kind: 'number', required: true, default: DEFAULTS.quantity },
      { label: 'List price override', kind: 'number', default: '' },
      { label: 'Region', kind: 'select', required: true, default: REGION_LABELS[DEFAULTS.region], options: labelled(REGION_LABELS) },
      { label: 'Currency', kind: 'select', required: true, default: DEFAULTS.currency, options: opts(['USD', 'EUR', 'GBP']) },
      { label: 'Term (months)', kind: 'number', required: true, default: DEFAULTS.durationInMonths },
      { label: 'Subscription type', kind: 'select', required: true, default: SUBSCRIPTION_TYPE_LABELS[DEFAULTS.subscriptionType], options: labelled(SUBSCRIPTION_TYPE_LABELS) },
    ],
  }],
});

/** Members of the frontend `PricingApprovalState` union (shared-models/pricing.model.ts). */
export const APPROVAL_STATES = ['COMPLIANT', 'DEAL_DESK_REQUIRED', 'CFO_REQUIRED', 'HARD_BLOCK'];

/* ------------------------------------------------------------------------------------------------
 * Bulk mode (BC-03-10A, matrix B01-B06 in docs/plans/2026-11-29-gitnexus-plan-pricing-simulator-uat.md).
 *
 * MOCK MODE ONLY: `runBulkSuite` intercepts every /api request with Playwright routes and refuses to
 * run without `mock: true`, so it can never reach a live or shared stack. The pure helpers
 * (`bulkContext`, `mockBulkResponse`, `BULK_CASES`) need no browser and are covered by simulator.test.mjs.
 * ---------------------------------------------------------------------------------------------- */

const SIMULATOR_PATH = page.path;

export const BULK = Object.freeze({
  endpoint: '/api/v1/pricing/simulate/bulk',
  executeEndpoint: EXECUTE_ENDPOINT,
  softCap: 50,
  testIds: {
    input: 'bulk-json-input',
    simulate: 'bulk-simulate',
    upload: 'bulk-file-input',
    download: 'bulk-download-results',
    summary: 'bulk-summary',
    viewport: 'bulk-virtual-viewport',
    validation: 'bulk-validation-error',
    requestError: 'bulk-request-error',
  },
});

/** Customers whose id starts with this prefix fail in the mock backend. */
export const MOCK_FAIL_PREFIX = 'CUST-FAIL';

/** A valid pricing context; `n` makes quote, customer and product ids unique unless overridden. */
export function bulkContext(n, overrides = {}) {
  return {
    customerExternalId: `CUST-${n}`,
    quoteExternalId: `Q-${n}`,
    region: DEFAULTS.region,
    currency: DEFAULTS.currency,
    durationInMonths: DEFAULTS.durationInMonths,
    subscriptionType: DEFAULTS.subscriptionType,
    lineItems: [{ productExternalId: `PROD-${n}`, lineItemType: 'SUBSCRIPTION', quantity: 1 }],
    ...overrides,
  };
}

export const bulkContexts = (count, make = bulkContext) => Array.from({ length: count }, (_, i) => make(i + 1));

/**
 * Deterministic stand-in for POST /simulate/bulk: result i belongs to context i. A failing context
 * returns a message naming its index; a passing one returns net 1000 + its product number, so a
 * result shown against the wrong input is detectable from the table alone.
 */
export function mockBulkResponse(contexts) {
  const results = contexts.map((context, index) => {
    if (String(context?.customerExternalId ?? '').startsWith(MOCK_FAIL_PREFIX)) {
      return { success: false, errorMessage: `Mock failure for context ${index + 1}` };
    }
    const productExternalId = context?.lineItems?.[0]?.productExternalId ?? '';
    const net = 1000 + (Number(productExternalId.replace(/\D/g, '')) || index + 1);
    return {
      success: true,
      approvalState: APPROVAL_STATES[0],
      lineResults: [{ productExternalId, quantity: 1, finalPrice: net }],
      waterfall: { netPrice: net },
      financialMetrics: { arr: net * 12 },
    };
  });
  const successfulRequests = results.filter((r) => r.success).length;
  return {
    totalRequests: results.length,
    successfulRequests,
    failedRequests: results.length - successfulRequests,
    totalExecutionTimeMs: results.length,
    results,
  };
}

const failing = (n) => bulkContext(n, { customerExternalId: `${MOCK_FAIL_PREFIX}-${n}` });
const five = (failAt) => bulkContexts(5, (n) => (failAt.includes(n) ? failing(n) : bulkContext(n)));
const ok = (n) => [`Q-${n}`, 'Success', String(1000 + n)];
const bad = (n) => [`Q-${n}`, 'Failed', ''];
const allOk = (count) => ({ total: count, ok: count, failed: 0 });

/**
 * Bulk cases. `input` returns the textarea text, or {upload} to use the file input. `posts` is how many
 * bulk requests the page must send; `alert` is a pattern the visible alert must match (null = none).
 * `rows` are [quote, status, net] triples that must be rendered (in order when `ordered`); `last` is the
 * expected final row after scrolling the virtual viewport to its end.
 */
export const BULK_CASES = [
  { id: 'B01.array', title: 'paste a JSON array', input: () => JSON.stringify(bulkContexts(3)),
    posts: 1, alert: null, summary: allOk(3), rows: [ok(1), ok(2), ok(3)], ordered: true },
  { id: 'B01.wrapper', title: 'paste a {contexts} wrapper', input: () => JSON.stringify({ contexts: bulkContexts(2) }),
    posts: 1, alert: null, summary: allOk(2), rows: [ok(1), ok(2)], ordered: true },
  { id: 'B02.upload', title: 'upload a JSON file', input: () => ({ upload: JSON.stringify({ contexts: bulkContexts(2) }) }),
    posts: 1, alert: null, summary: allOk(2), rows: [ok(1), ok(2)], ordered: true },
  { id: 'B03.invalid-json', title: 'malformed JSON sends no POST', input: () => '{not json', posts: 0, alert: /invalid json/i },
  { id: 'B03.blank', title: 'blank input sends no POST', input: () => '   ', posts: 0, alert: /invalid json/i },
  { id: 'B03.one-context', title: 'one context sends no POST', input: () => JSON.stringify([bulkContext(1)]),
    posts: 0, alert: /at least 2 pricing contexts/i },
  { id: 'B03.single-object', title: 'a bare context object sends no POST', input: () => JSON.stringify(bulkContext(1)),
    posts: 0, alert: /at least 2 pricing contexts/i },
  { id: 'B03.null-entry', title: 'null entry names its context', input: () => JSON.stringify([bulkContext(1), null]),
    posts: 0, alert: /Context 2: expected an object but got null/ },
  { id: 'B03.empty-lines', title: 'empty lineItems names its context',
    input: () => JSON.stringify([bulkContext(1), bulkContext(2, { lineItems: [] })]),
    posts: 0, alert: /Context 2: lineItems is empty/ },
  { id: 'B03.no-lines', title: 'missing lineItems names its context',
    input: () => JSON.stringify([bulkContext(1), bulkContext(2), { quoteExternalId: 'Q-3' }]),
    posts: 0, alert: /Context 3: lineItems is missing/ },
  { id: 'B03.cap-50', title: '50 contexts: no warning', input: () => JSON.stringify(bulkContexts(50)),
    posts: 1, alert: null, capWarning: false, summary: allOk(50), last: ok(50) },
  { id: 'B03.cap-51', title: '51 contexts: warning, still sends', input: () => JSON.stringify(bulkContexts(51)),
    posts: 1, alert: null, capWarning: true, summary: allOk(51), last: ok(51) },
  { id: 'B03.cap-200', title: '200 contexts (mock): last virtual row', input: () => JSON.stringify(bulkContexts(200)),
    posts: 1, alert: null, capWarning: true, summary: allOk(200), last: ok(200) },
  { id: 'B04.all-fail', title: 'every row fails', input: () => JSON.stringify(five([1, 2, 3, 4, 5])),
    posts: 1, alert: null, summary: { total: 5, ok: 0, failed: 5 }, rows: [1, 2, 3, 4, 5].map(bad), ordered: true },
  { id: 'B05.fail-first', title: 'mixed: first fails', input: () => JSON.stringify(five([1])),
    posts: 1, alert: null, summary: { total: 5, ok: 4, failed: 1 }, rows: [bad(1), ok(2), ok(3), ok(4), ok(5)], ordered: true },
  { id: 'B05.fail-middle', title: 'mixed: middle fails', input: () => JSON.stringify(five([3])),
    posts: 1, alert: null, summary: { total: 5, ok: 4, failed: 1 }, rows: [ok(1), ok(2), bad(3), ok(4), ok(5)], ordered: true },
  { id: 'B05.fail-last', title: 'mixed: last fails', input: () => JSON.stringify(five([5])),
    posts: 1, alert: null, summary: { total: 5, ok: 4, failed: 1 }, rows: [ok(1), ok(2), ok(3), ok(4), bad(5)], ordered: true },
  { id: 'B06.dup-quote', title: 'duplicate quote ids keep their own results',
    input: () => JSON.stringify([bulkContext(1), failing(2), bulkContext(3)].map((c) => ({ ...c, quoteExternalId: 'Q-DUP' }))),
    posts: 1, alert: null, summary: { total: 3, ok: 2, failed: 1 },
    rows: [['Q-DUP', 'Success', '1001'], ['Q-DUP', 'Failed', ''], ['Q-DUP', 'Success', '1003']], ordered: true },
  { id: 'B06.dup-customer', title: 'duplicate customer ids keep their own results',
    input: () => JSON.stringify(bulkContexts(3, (n) => bulkContext(n, { customerExternalId: 'CUST-DUP' }))),
    posts: 1, alert: null, summary: allOk(3), rows: [ok(1), ok(2), ok(3)], ordered: true },
];

const textOf = async (locator) => ((await locator.count()) ? (await locator.first().innerText()).trim() : '');
const firstLine = (error) => String(error?.message ?? error).split('\n')[0];

/** Rows currently rendered by the virtual viewport as [quote, status, net]. */
async function visibleRows(page) {
  const rows = await page.locator('[data-testid="bulk-virtual-viewport"] tr.virtual-row').evaluateAll((trs) =>
    trs.map((tr) => [...tr.querySelectorAll('td')].map((td) => td.textContent.trim())));
  return rows.map((cells) => [cells[0], cells[4], cells[6] ?? '']);
}

async function setBulkInput(page, input) {
  const { testIds } = BULK;
  if (typeof input === 'object') {
    await page.getByTestId(testIds.upload).setInputFiles({
      name: 'contexts.json', mimeType: 'application/json', buffer: Buffer.from(input.upload),
    });
    await page.waitForFunction((id) => document.querySelector(`[data-testid="${id}"]`).value.length > 0, testIds.input);
  } else {
    await page.getByTestId(testIds.input).fill(input);
  }
}

const singleContext = {
  customerExternalId: 'CUST-GOLD-001',
  quoteExternalId: 'Q-SIM-001',
  region: DEFAULTS.region,
  currency: DEFAULTS.currency,
  durationInMonths: DEFAULTS.durationInMonths,
  subscriptionType: DEFAULTS.subscriptionType,
  lineItems: [{ productExternalId: 'PROD-001', lineItemType: DEFAULT_LINE_TYPE, quantity: DEFAULTS.quantity }],
};

/** Mock every API call and verify the complete set of writes between consecutive checks. */
export async function installBulkMocks(page, base) {
  // The gateway CSRF interceptor refuses writes without this cookie; the mock backend never checks it.
  await page.context().addCookies([{ name: 'XSRF-TOKEN', value: 'mock-csrf-token', url: base }]);
  const expectedOrigin = new URL(base).origin;
  const pending = [];
  function verifyPost(endpoint, body) {
    const writes = pending.splice(0);
    const paths = writes.map((write) => write.endpoint);
    assert.deepEqual(paths, endpoint ? [endpoint] : [],
      `Unexpected POSTs or writes: expected ${endpoint ?? 'none'}, saw ${paths.join(', ') || 'none'}`);
    if (endpoint) assert.deepEqual(writes[0].body, body, `Unexpected POST payload for ${endpoint}`);
  }
  const calls = {
    bulk: [], execute: 0, other: [], bulkStatus: 200,
    verifyBulk(contexts) {
      verifyPost(contexts ? BULK.endpoint : null, { contexts });
    },
    verifySingle(action, status) {
      const simulate = action === 'simulate';
      verifyPost(simulate ? SIMULATE_ENDPOINT : EXECUTE_ENDPOINT, singleContext);
      const expected = simulate ? 'Simulation OK — not audited' : 'Audited execute OK';
      assert.equal(status, `${expected} — approval APPROVED · 12 ms`, 'Unexpected single status');
    },
  };
  await page.route('**/api/**', async (route) => {
    const request = route.request();
    const { origin, pathname, search } = new URL(request.url());
    const method = request.method();
    const json = (status, body) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) });
    if (method === 'GET' || method === 'HEAD') {
      calls.other.push(`${method} ${pathname}`);
      return json(200, []);
    }
    if (origin !== expectedOrigin || search || method !== 'POST' ||
        ![BULK.endpoint, SIMULATE_ENDPOINT, EXECUTE_ENDPOINT].includes(pathname)) {
      pending.push({ endpoint: `rejected ${method} ${pathname}` });
      return route.abort();
    }
    let body;
    try {
      body = request.postDataJSON();
    } catch {
      pending.push({ endpoint: `invalid JSON at ${pathname}` });
      return route.abort();
    }
    pending.push({ endpoint: pathname, body });
    if (pathname === BULK.endpoint) {
      if (!Array.isArray(body?.contexts)) return route.abort();
      calls.bulk.push(body);
      if (calls.bulkStatus !== 200) {
        return json(calls.bulkStatus, { errorCode: 'PRICING_UNAVAILABLE', message: 'Pricing engine down' });
      }
      return json(200, mockBulkResponse(body.contexts));
    }
    if (pathname === EXECUTE_ENDPOINT) calls.execute += 1;
    return json(200, syntheticSimulateResult(body));
  });
  return calls;
}

/**
 * Run every bulk case against the running app in MOCK mode. Resolves to [{id, ok, detail}]; failed
 * assertions are reported, not thrown, so the caller decides the exit code.
 * @param {import('playwright').Page} page
 * @param {{base:string, mock:boolean}} options
 */
export async function runBulkSuite(page, { base, mock }) {
  if (mock !== true) {
    throw new Error('runBulkSuite is mock-mode only: pass { mock: true }. Live/shared stacks are not supported.');
  }
  const { testIds } = BULK;
  const calls = await installBulkMocks(page, base);
  const results = [];
  const record = (id, passed, detail = '') => results.push({ id, ok: passed, detail });
  const openPage = () => page.goto(`${base}${SIMULATOR_PATH}`, { waitUntil: 'domcontentloaded' });
  const openBulk = async () => {
    await openPage();
    await page.getByRole('tab', { name: 'Bulk' }).click();
    await page.getByTestId(testIds.input).waitFor();
  };

  for (const c of BULK_CASES) {
    try {
      await openBulk();
      const input = c.input();
      await setBulkInput(page, input);
      await page.getByTestId(testIds.simulate).click();
      await page.waitForTimeout(300);
      const problems = [];
      const parsed = c.posts ? JSON.parse(typeof input === 'string' ? input : input.upload) : null;
      const contexts = Array.isArray(parsed) ? parsed : parsed?.contexts;
      const alertText = await textOf(page.locator('cpq-bulk-simulator [role="alert"]'));
      if (c.alert === null ? alertText !== '' : !c.alert.test(alertText)) problems.push(`alert ${JSON.stringify(alertText)} vs ${c.alert}`);
      if (c.capWarning !== undefined) {
        const warned = (await page.locator('cpq-bulk-simulator .cap-warning').count()) > 0;
        if (warned !== c.capWarning) problems.push(`cap warning ${warned}, expected ${c.capWarning}`);
      }
      if (c.summary) {
        const text = await textOf(page.getByTestId(testIds.summary));
        const got = [/Total requests:\s*(\d+)/, /Successful requests:\s*(\d+)/, /Failed requests:\s*(\d+)/]
          .map((re) => Number(re.exec(text)?.[1]));
        const want = [c.summary.total, c.summary.ok, c.summary.failed];
        if (got.join() !== want.join()) problems.push(`summary ${got} vs ${want}`);
      }
      if (c.rows) {
        const seen = (await visibleRows(page)).map((r) => r.join('|'));
        const want = c.rows.map((r) => r.join('|'));
        if (c.ordered ? seen.slice(0, want.length).join() !== want.join() : want.some((w) => !seen.includes(w))) {
          problems.push(`rows ${seen.join(' ; ')} vs ${want.join(' ; ')}`);
        }
      }
      if (c.last) {
        await page.getByTestId(testIds.viewport).evaluate((el) => { el.scrollTop = el.scrollHeight; });
        await page.waitForTimeout(150);
        const last = (await visibleRows(page)).at(-1)?.join('|');
        if (last !== c.last.join('|')) problems.push(`last row ${last} vs ${c.last.join('|')}`);
      }
      if (c.summary) {
        const [download] = await Promise.all([page.waitForEvent('download'), page.getByTestId(testIds.download).click()]);
        const { readFile } = await import('node:fs/promises');
        const body = JSON.parse(await readFile(await download.path(), 'utf8'));
        const sent = contexts.length;
        if (body.results.length !== sent) problems.push(`download has ${body.results.length} results for ${sent} contexts`);
      }
      calls.verifyBulk(contexts);
      record(c.id, problems.length === 0, problems.join('; ') || c.title);
    } catch (error) {
      record(c.id, false, firstLine(error));
    }
  }

  // Request-level failure: shown apart from validation, with HTTP status and error code.
  try {
    const contexts = bulkContexts(2);
    calls.bulkStatus = 503;
    await openBulk();
    await setBulkInput(page, JSON.stringify(contexts));
    await page.getByTestId(testIds.simulate).click();
    await page.getByTestId(testIds.requestError).waitFor();
    const text = await textOf(page.getByTestId(testIds.requestError));
    const validationShown = (await page.getByTestId(testIds.validation).count()) > 0;
    calls.verifyBulk(contexts);
    const passed = /HTTP 503, PRICING_UNAVAILABLE/.test(text) && !validationShown;
    record('B03.request-failure', passed, passed ? 'HTTP status and code shown, no validation alert' : `text=${JSON.stringify(text)} validation=${validationShown}`);
  } catch (error) {
    record('B03.request-failure', false, firstLine(error));
  } finally {
    calls.bulkStatus = 200;
  }

  for (const [id, action, button] of [
    ['B06.single-regression', 'simulate', 'simulator-simulate'],
    ['B06.audited-execute', 'execute', 'simulator-audited-execute'],
  ]) {
    try {
      await openPage();
      await page.getByRole('textbox', { name: 'Customer external ID' }).fill(singleContext.customerExternalId);
      await page.getByRole('textbox', { name: 'Product external ID' }).fill(singleContext.lineItems[0].productExternalId);
      await page.getByTestId(button).click();
      const status = page.locator('.success-banner[role="status"] span');
      await status.waitFor();
      calls.verifySingle(action, (await status.innerText()).trim());
      record(id, true, `one ${action} POST, no other writes`);
    } catch (error) {
      record(id, false, firstLine(error));
    }
  }
  return results;
}


export default { page };
