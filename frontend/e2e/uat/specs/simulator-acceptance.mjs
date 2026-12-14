/**
 * Single-simulator acceptance. Synthetic fixtures only.
 * POST /api/v1/pricing/simulate is answered in the browser. Every other write,
 * including POST /api/v1/pricing/execute, is aborted and never forwarded.
 * The runner refuses the dev server (:4200) and the API ports (:8080, :8081).
 */
import assert from 'node:assert/strict';

export const SIMULATE_ENDPOINT = '/api/v1/pricing/simulate';
export const EXECUTE_ENDPOINT = '/api/v1/pricing/execute';
export const COMPARE_PATH = '/rule-sets';
export const DEFAULT_LINE_TYPE = 'SAAS_SEAT_NAMED';
export const TERM_MONTHS = 12;
export const PRICE_BOOK_REGIONS = Object.freeze([
  'DEMO-NA',
  'DEMO-EMEA',
  'DEMO-APAC',
  'DEMO-LATAM',
  'DEMO-GLOBAL',
]);

const LIVE_PORTS = new Set(['4200', '8080', '8081']);
const LINE_TYPE_LABEL = 'SaaS Named Seat';

export const ACCEPTANCE_CASES = Object.freeze([
  {
    id: 'S01.simulate',
    title: 'Simulate posts the synthetic named-seat context and does not execute',
    action: 'simulate',
  },
  {
    id: 'S02.execute-labeled',
    title: 'Audited execute stays visible and is not invoked',
    action: 'inspect-execute',
  },
  {
    id: 'S03.rule-sets-link',
    title: 'Managed comparison links to rule sets',
    action: 'inspect-link',
    href: COMPARE_PATH,
  },
]);

/** Offline fixture. The quote id is synthetic and is not the page's fixed seed. */
export function syntheticSingleContext(overrides = {}) {
  const lineItems = [
    {
      productExternalId: 'DEMO-SKU-002',
      lineItemType: DEFAULT_LINE_TYPE,
      quantity: 100,
    },
  ];
  return {
    customerExternalId: 'CUST-SYN-001',
    quoteExternalId: 'Q-SIM-SYN-001',
    region: 'DEMO-NA',
    currency: 'USD',
    durationInMonths: TERM_MONTHS,
    subscriptionType: 'NEW',
    ...overrides,
    lineItems: overrides.lineItems ?? lineItems,
  };
}

/**
 * Body the single page must POST. quoteExternalId stays the page seed because
 * the form does not edit it.
 */
export function pageSimulateBody() {
  return syntheticSingleContext({ quoteExternalId: 'Q-SIM-001' });
}

/** Deterministic stand-in. Numbers are sentinels, not a pricing calculation. */
export function syntheticSimulateResult(context) {
  const line = context?.lineItems?.[0] ?? syntheticSingleContext().lineItems[0];
  const quantity = Number(line.quantity ?? 1);
  const listPrice = 25;
  const unitPrice = 23;
  const finalPrice = unitPrice * quantity;
  return {
    success: true,
    approvalState: 'APPROVED',
    executionTimeMs: TERM_MONTHS,
    explanationCodes: ['SYNTHETIC_SIMULATE'],
    lineResults: [
      {
        productExternalId: line.productExternalId,
        lineItemType: line.lineItemType,
        quantity,
        listPrice,
        unitPrice,
        finalPrice,
        explanationCodes: ['SYNTHETIC_SIMULATE'],
      },
    ],
    waterfall: { netPrice: finalPrice, approvalState: 'APPROVED' },
    financialMetrics: { arr: finalPrice, estimatedMarginPct: 40 },
  };
}

/** @returns {'simulate' | 'read' | 'reject'} */
export function classifyApiCall(method, pathname) {
  const verb = String(method ?? '').toUpperCase();
  if (verb === 'POST' && pathname === SIMULATE_ENDPOINT) return 'simulate';
  if (verb === 'GET' || verb === 'HEAD') return 'read';
  return 'reject';
}

export function assertSyntheticBase(base) {
  const url = URL.parse(String(base ?? ''));
  if (
    !url ||
    url.protocol !== 'http:' ||
    !['127.0.0.1', 'localhost'].includes(url.hostname) ||
    !url.port
  ) {
    throw new Error('Acceptance base must be an explicit loopback origin.');
  }
  if (LIVE_PORTS.has(url.port)) {
    throw new Error(
      `Refusing live service port ${url.port}. Serve an isolated static build on another loopback port.`,
    );
  }
  return url.origin;
}

function emptyCalls() {
  return { simulate: [], reads: [], rejected: [] };
}

function fulfill(route, status, body) {
  return route.fulfill({
    status,
    contentType: 'application/json',
    body: JSON.stringify(body),
  });
}

/**
 * Answer one intercepted /api call. Never calls route.continue().
 * @param {{ request: () => { method: () => string, url: () => string, postDataJSON?: () => unknown }, abort: () => unknown, fulfill: (payload: object) => unknown }} route
 */
export async function handleSyntheticApi(route, calls) {
  const request = route.request();
  const pathname = new URL(request.url()).pathname;
  const decision = classifyApiCall(request.method(), pathname);
  if (decision === 'simulate') {
    let body = null;
    try {
      body = request.postDataJSON?.() ?? null;
    } catch {
      body = null;
    }
    calls.simulate.push(body);
    return fulfill(route, 200, syntheticSimulateResult(body ?? syntheticSingleContext()));
  }
  if (decision === 'read') {
    calls.reads.push(`${request.method().toUpperCase()} ${pathname}`);
    const payload = pathname.endsWith('/csrf') ? { token: 'synthetic' } : [];
    return fulfill(route, 200, payload);
  }
  calls.rejected.push(`${request.method().toUpperCase()} ${pathname}`);
  return route.abort();
}

async function chooseOption(page, testId, label) {
  await page.getByTestId(testId).click();
  await page.getByRole('option', { name: label, exact: true }).click();
}

/**
 * @param {import('playwright').Page} page
 * @param {{ mock?: boolean, base?: string }} options
 */
export async function runSimulatorAcceptance(page, options = {}) {
  if (options.mock !== true) {
    throw new Error(
      'runSimulatorAcceptance is synthetic mock only: pass { mock: true }. Live stacks are not supported.',
    );
  }
  const origin = assertSyntheticBase(options.base);
  const calls = emptyCalls();
  await page.context().addCookies([
    { name: 'XSRF-TOKEN', value: 'synthetic-csrf', url: origin },
  ]);
  await page.route('**/api/**', (route) => handleSyntheticApi(route, calls));
  await page.goto(`${origin}/pricing/simulator`, { waitUntil: 'domcontentloaded' });

  const expected = pageSimulateBody();
  await page.getByRole('textbox', { name: 'Customer external ID' }).fill(expected.customerExternalId);
  await page.getByRole('textbox', { name: 'Product external ID' }).fill(expected.lineItems[0].productExternalId);
  await page.getByRole('spinbutton', { name: 'Quantity' }).fill(String(expected.lineItems[0].quantity));
  await page.getByRole('spinbutton', { name: 'Term (months)' }).fill(String(expected.durationInMonths));
  await chooseOption(page, 'simulator-line-type', LINE_TYPE_LABEL);
  await chooseOption(page, 'simulator-region', expected.region);
  await page.getByTestId('simulator-simulate').click();
  await page.getByText('Simulation OK').waitFor();

  assert.deepEqual(calls.simulate, [expected]);
  assert.equal(calls.rejected.length, 0, `rejected ${calls.rejected.join(', ')}`);
  const banner = await page.locator('.success-banner').innerText();
  assert.match(banner, /Simulation OK/);
  assert.match(banner, /not audited/);

  const audited = page.getByTestId('simulator-audited-execute');
  assert.equal((await audited.innerText()).trim(), 'Audited execute');
  const link = page.getByTestId('simulator-compare-link');
  assert.equal(await link.getAttribute('href'), COMPARE_PATH);
  assert.equal(calls.simulate.length, 1);

  return ACCEPTANCE_CASES.map((item) => ({ id: item.id, ok: true, detail: item.title }));
}
