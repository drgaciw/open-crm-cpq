/**
 * Mock-browser Single lane. Serve the built CRM SPA on an owned, isolated loopback port.
 * node e2e/uat/specs/simulator-single-uat.mjs --base-url http://127.0.0.1:14171 \
 *   --engine chromium --artifact-dir /tmp/simulator-single-uat
 * Add --case R02 (or repeat --case) for focused replay.
 * No pricing rules, default price selection, server rounding, approval decisions or audit writes
 * are tested here: the mock replies are fixed inputs to the real UI, not a pricing implementation.
 */
import assert from 'node:assert/strict';
import { mkdir } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { parseArgs } from 'node:util';
import { chromium, errors, firefox, webkit } from 'playwright';
import { controlLocator, fillField, scopeLocator } from '../../lib/fields.mjs';
import { dismissSnackbars } from '../../lib/overlays.mjs';
import { createReport } from '../../lib/report.mjs';
import { APPROVAL_STATES, page as spec } from './simulator.mjs';
import {
  DEFAULT_LINE_TYPE,
  EXECUTE_ENDPOINT as EXECUTE,
  SIMULATE_ENDPOINT as SIMULATE,
} from './simulator-acceptance.mjs';

const CSRF = '/api/v1/csrf';
const TOKEN = 'single-uat-csrf';
const TIMESTAMP = '2026-11-29T12:00:00Z';
const TIMEOUT = 5_000;
const ENGINES = { chromium, firefox, webkit };
const [COBALT, AMBER] = ['single-cobalt-v1', 'single-amber-v1'];
const SYMBOL = { USD: '$', EUR: '€', GBP: '£' };
const FIELDS = spec.forms[0].fields;
const [
  CUSTOMER,
  PRODUCT,
  QUANTITY,
  OVERRIDE,
  REGION,
  CURRENCY,
  termField,
  SUBSCRIPTION,
] = FIELDS;
const TERM = { ...termField, label: 'Term (months)' };

// Every pair of levels across quantity, region, subscription, currency and term occurs at
// least once. S03 also exercises the three adjacent quantities with all other inputs fixed.
const PAIRWISE = [
  [1, 'NA', 'NEW', 'USD', 36],
  [1, 'EMEA', 'RENEWAL', 'EUR', 12],
  [1, 'APAC', 'AMENDMENT', 'GBP', 1],
  [1, 'LATAM', 'NEW', 'USD', 1],
  [9, 'NA', 'RENEWAL', 'GBP', 36],
  [9, 'EMEA', 'AMENDMENT', 'USD', 12],
  [9, 'APAC', 'NEW', 'EUR', 1],
  [9, 'LATAM', 'RENEWAL', 'GBP', 12],
  [10, 'NA', 'AMENDMENT', 'EUR', 12],
  [10, 'EMEA', 'NEW', 'GBP', 1],
  [10, 'APAC', 'RENEWAL', 'USD', 36],
  [10, 'LATAM', 'AMENDMENT', 'EUR', 36],
  [11, 'NA', 'NEW', 'USD', 12],
  [11, 'EMEA', 'RENEWAL', 'EUR', 36],
  [11, 'APAC', 'AMENDMENT', 'GBP', 12],
  [11, 'LATAM', 'NEW', 'USD', 1],
  [10000, 'NA', 'RENEWAL', 'GBP', 1],
  [10000, 'EMEA', 'AMENDMENT', 'USD', 36],
  [10000, 'APAC', 'NEW', 'EUR', 1],
  [10000, 'LATAM', 'RENEWAL', 'GBP', 12],
];

function fixtureContext(seed, options = {}) {
  const {
    quantity = 5,
    region = 'NA',
    subscriptionType = 'NEW',
    currency = 'USD',
    term = 12,
    customer = `CUSTOMER-${seed}`,
    product = `PRODUCT-${seed}`,
    override,
  } = options;
  return {
    customerExternalId: customer,
    quoteExternalId: 'Q-SIM-001',
    region,
    currency,
    durationInMonths: term,
    subscriptionType,
    lineItems: [
      {
        productExternalId: product,
        lineItemType: DEFAULT_LINE_TYPE,
        quantity,
        ...(override === undefined ? {} : { listPriceOverride: override }),
      },
    ],
  };
}

export function fixtureResult(
  context,
  {
    approvalState = 'APPROVED',
    priceSource = 'MOCK_DEFAULT',
    executionTimeMs = 7,
    variant = 0,
    audited = false,
  } = {},
) {
  // Wire number + independently specified two-decimal display. These are sentinels for binding
  // and formatting (including fractional cents), not a claim about calculated pricing.
  const [list, unit, final, net, arr] = [
    [
      [101.125, '101.13'],
      [89.5, '89.50'],
      [447.55, '447.55'],
      [448.75, '448.75'],
      [5385, '5,385.00'],
    ],
    [
      [25.25, '25.25'],
      [12.345, '12.35'],
      [100, '100.00'],
      [101, '101.00'],
      [1212, '1,212.00'],
    ],
  ][variant];
  const { productExternalId, quantity, lineItemType } = context.lineItems[0];
  const cash = (amount) => `${SYMBOL[context.currency]}${amount[1]}`;
  const banner = audited ? 'Audited execute OK' : 'Simulation OK — not audited';
  return {
    endpoint: audited ? EXECUTE : SIMULATE,
    json: {
      success: true,
      timestamp: TIMESTAMP,
      data: {
        success: true,
        approvalState,
        executionTimeMs,
        explanationCodes: [priceSource],
        lineResults: [
          {
            productExternalId,
            lineItemType,
            quantity,
            listPrice: list[0],
            unitPrice: unit[0],
            finalPrice: final[0],
          },
        ],
        waterfall: { netPrice: net[0] },
        financialMetrics: { arr: arr[0], estimatedMarginPct: 40 },
      },
    },
    display: {
      status: `${banner} — approval ${approvalState} · ${executionTimeMs} ms`,
      net: cash(net),
      arr: cash(arr),
      margin: '40%',
      cells: [
        productExternalId,
        String(quantity),
        cash(list),
        cash(unit),
        cash(final),
      ],
    },
  };
}

function isolatedOrigin(baseUrl) {
  const url = typeof baseUrl === 'string' ? URL.parse(baseUrl) : null;
  assert(
    url?.protocol === 'http:' &&
      url.hostname === '127.0.0.1' &&
      url.port &&
      !['4200', '8080', '8081'].includes(url.port) &&
      url.pathname === '/' &&
      !url.username &&
      !url.password &&
      !url.search &&
      !url.hash,
    'Pass the explicit origin of an owned, isolated http://127.0.0.1:<port> static CRM listener (not :4200/:8080/:8081).',
  );
  return url.origin;
}

async function visibleText(locator) {
  await locator.waitFor({ state: 'visible' });
  return (await locator.innerText()).trim().replace(/\s+/g, ' ');
}

async function fulfillSinglePost(route, evidence, reply) {
  const request = route.request();
  reply.onRequest?.();
  let input;
  try {
    input = request.postDataJSON();
  } catch {
    evidence.violations.push('Single POST did not contain JSON');
    return route.abort();
  }
  const post = {
    endpoint: new URL(request.url()).pathname,
    method: 'POST',
    input,
    status: reply.status ?? 200,
    ...(reply?.abort ? { transportError: reply.abort } : {}),
  };
  evidence.posts.push(post);
  if (request.headers()['x-xsrf-token'] !== TOKEN) {
    evidence.violations.push('Missing synthetic CSRF header');
    return route.abort();
  }
  const started = Date.now();
  try {
    await reply.hold;
    return await (reply.abort
      ? route.abort(reply.abort)
      : route.fulfill({ status: post.status, json: reply.json }));
  } finally {
    post.durationMs = Date.now() - started;
  }
}

export async function mockApi(context, origin, evidence, mockQueue) {
  await context.route('**/*', (route) => {
    const request = route.request();
    const { origin: target, pathname, search } = new URL(request.url());
    const method = request.method();
    const isApi =
      /^\/api(?:\/|$)/.test(pathname) ||
      ['xhr', 'fetch', 'eventsource'].includes(request.resourceType());
    if (target !== origin) {
      if (isApi)
        evidence.violations.push(`Blocked cross-origin ${method} ${pathname}`);
      return route.abort(); // Includes the shell's external fonts.
    }
    if (pathname === CSRF && !search && method === 'GET') {
      return route.fulfill({
        status: 200,
        json: { token: TOKEN },
        headers: { 'set-cookie': `XSRF-TOKEN=${TOKEN}; Path=/; SameSite=Lax` },
      });
    }
    // Exercise manual entry without a seeded demo catalog.
    if (method === 'GET' && pathname === '/api/v1/price-books' && search === '?region=DEMO-NA&size=1') {
      return route.fulfill({ status: 200, json: { content: [] } });
    }
    // Only the selected action may consume the next response. Never forward writes.
    if (pathname === mockQueue[0]?.endpoint && !search && method === 'POST')
      return fulfillSinglePost(route, evidence, mockQueue.shift());
    if (isApi || !['GET', 'HEAD'].includes(method)) {
      evidence.violations.push(`Unmocked same-origin ${method} ${pathname}`);
      return route.abort();
    }
    return route.continue(); // Same-origin static shell and assets only.
  });
  await context.routeWebSocket('**/*', (socket) => socket.close());
}

async function singlePage(context, origin, evidence, mockQueue) {
  await mockApi(context, origin, evidence, mockQueue);
  const page = await context.newPage();
  page.setDefaultTimeout(TIMEOUT);
  const response = await page.goto(new URL(spec.path, origin).href, {
    waitUntil: 'domcontentloaded',
    timeout: 15_000,
  });
  assert.equal(
    response?.status(),
    200,
    'Owned CRM static listener must serve the simulator route',
  );
  await page
    .getByRole('heading', { name: spec.heading, exact: true })
    .waitFor();
  const scope = scopeLocator(page, spec.forms[0].scope);
  const result = scopeLocator(page, { kind: 'card', title: 'Result' });
  const button = page.getByTestId('simulator-simulate');
  const auditedButton = page.getByTestId('simulator-audited-execute');
  const control = (field) => controlLocator(scope, field);
  const fill = (field, value) => fillField(page, scope, field, value);
  const resultStatus = (text) =>
    result.getByRole('status').getByText(text, { exact: true });

  async function setForm(body, paddedIds = false) {
    const line = body.lineItems[0];
    const id = (value) => (paddedIds ? `  ${value}  ` : value);
    for (const [field, value] of [
      [CUSTOMER, id(body.customerExternalId)],
      [PRODUCT, id(line.productExternalId)],
      [QUANTITY, line.quantity],
      [OVERRIDE, line.listPriceOverride ?? ''],
      [REGION, body.region],
      [CURRENCY, body.currency],
      [TERM, body.durationInMonths],
      [SUBSCRIPTION, body.subscriptionType],
    ]) {
      const label = field.options?.find(
        (option) => option.value === value,
      )?.label;
      await fill(field, label ?? value);
    }
  }

  async function checkResult(reply) {
    const { display } = reply;
    const actual = { status: await visibleText(resultStatus(display.status)) };
    for (const [key, label] of [
      ['net', 'Net'],
      ['arr', 'ARR'],
      ['margin', 'Margin'],
    ]) {
      const metric = result
        .locator('.metric')
        .filter({ has: page.getByText(label, { exact: true }) });
      actual[key] = await visibleText(metric.locator('.metric-value'));
    }
    const table = result.getByRole('table');
    await table.waitFor();
    actual.cells = (
      await table.locator('tbody').getByRole('cell').allTextContents()
    ).map((text) => text.trim());
    evidence.rendered.push({ expected: display, actual });
    assert.deepEqual(
      actual,
      display,
      'Rendered mock response differs (Single result)',
    );
    return actual;
  }

  function checkPost(index, body, endpoint = SIMULATE) {
    const sent = evidence.posts[index];
    assert(sent, `Expected ${endpoint} POST #${index + 1}`);
    assert.equal(sent.endpoint, endpoint);
    assert.deepEqual(
      sent.input,
      body,
      `Single pricing context at POST #${index + 1}`,
    );
    assert.equal(
      evidence.posts.length,
      index + 1,
      'Expected exactly one pricing POST per accepted action',
    );
  }

  async function success(body, options = {}) {
    const reply = fixtureResult(body, options);
    const index = evidence.posts.length;
    evidence.expectedInputs.push(body);
    mockQueue.push(reply);
    const action = options.audited ? auditedButton : button;
    await (options.keyboard ? page.keyboard.press('Enter') : action.click());
    const actual = await checkResult(reply);
    checkPost(index, body, reply.endpoint);
    return actual;
  }

  async function failure(body, reply, message) {
    const index = evidence.posts.length;
    evidence.expectedInputs.push(body);
    mockQueue.push({ ...reply, endpoint: SIMULATE });
    await button.click();
    const status = result
      .getByRole('status')
      .filter({ hasText: 'Simulation failed' });
    const actual = await visibleText(
      status.getByText(message, { exact: typeof message === 'string' }),
    );
    evidence.rendered.push({ expectedError: String(message), actual });
    checkPost(index, body);
    assert.equal(
      await result.locator('.metric, .line-table, .success-banner').count(),
      0,
      'No stale success UI after failure',
    );
    assert.equal(
      await button.isEnabled(),
      true,
      'Single retries are enabled after failure',
    );
    await dismissSnackbars(page);
  }

  async function noPost(action) {
    const attempt = page
      .waitForRequest((r) => r.method() === 'POST', { timeout: 300 })
      .then(
        () => true,
        (err) => {
          if (err instanceof errors.TimeoutError) return false;
          throw err;
        },
      );
    const [observed] = await Promise.all([attempt, action()]);
    assert.equal(observed, false, 'Unexpected POST after blocked action');
  }

  async function invalid(field, value, message) {
    await fill(field, value);
    await control(field).blur();
    if (message)
      assert.equal(
        await visibleText(scope.getByText(message, { exact: true })),
        message,
      );
    assert.equal(
      await button.isDisabled(),
      true,
      `${field.label} ${JSON.stringify(value)} must disable Simulate`,
    );
    await noPost(async () => {
      const { x, y, width, height } = await button.boundingBox();
      await page.mouse.click(x + width / 2, y + height / 2);
      await control(field).press('Enter');
    });
    evidence.blockedInputs.push({ field: field.label, value });
  }

  return {
    page,
    button,
    auditedButton,
    holdSimulation(body) {
      const { promise: hold, resolve: release } = Promise.withResolvers();
      const { promise: requested, resolve: onRequest } =
        Promise.withResolvers();
      const reply = { ...fixtureResult(body), hold, onRequest };
      evidence.expectedInputs.push(body);
      mockQueue.push(reply);
      return { reply, release, requested };
    },
    result,
    control,
    setForm,
    success,
    failure,
    invalid,
    checkPost,
    checkResult,
    noPost,
  };
}

function httpError(status, message, errorCode) {
  return {
    status,
    json: { success: false, timestamp: TIMESTAMP, message, errorCode },
  };
}

const CASES = [
  ...['NEW', 'RENEWAL', 'AMENDMENT'].map((type, i) => [
    `S0${i + 1}`,
    `${type} pairwise payloads and mock amount rendering`,
    i % 2 ? AMBER : COBALT,
    async (sim, seed) => {
      const rows = PAIRWISE.filter((row) => row[2] === type);
      if (i === 2)
        rows.push(...[9, 10, 11].map((q) => [q, 'NA', type, 'EUR', 12]));
      for (const [
        index,
        [quantity, region, subscriptionType, currency, term],
      ] of rows.entries()) {
        const body = fixtureContext(seed, {
          quantity,
          region,
          subscriptionType,
          currency,
          term,
        });
        await sim.setForm(body, true);
        await sim.success(body, {
          variant: index % 2,
          executionTimeMs: 7 + index,
        });
      }
    },
  ]),
  [
    'S04',
    'Blank, zero, fractional-cent and large override; negative blocked by form',
    AMBER,
    async (sim, seed) => {
      for (const [i, override] of [
        undefined,
        0,
        12.345,
        123456789.01,
      ].entries()) {
        const body = fixtureContext(seed, { override });
        await sim.setForm(body);
        await sim.success(body, { variant: i % 2, executionTimeMs: i });
      }
      await sim.invalid(OVERRIDE, '-0.01');
      const body = fixtureContext(seed);
      await sim.setForm(body);
      await sim.success(body, { executionTimeMs: 12 });
    },
  ],
  [
    'S05',
    'Blank/whitespace IDs and zero/negative/fractional quantity and term do not POST',
    COBALT,
    async (sim, seed) => {
      const body = fixtureContext(seed);
      for (const [field, values, restored, message] of [
        [CUSTOMER, ['', '   '], body.customerExternalId],
        [PRODUCT, ['', '   '], body.lineItems[0].productExternalId],
        [
          QUANTITY,
          ['', '0', '-1', '1.5'],
          body.lineItems[0].quantity,
          'Enter a whole quantity.',
        ],
        [
          TERM,
          ['', '0', '-1', '1.5'],
          body.durationInMonths,
          'Enter a whole number of months.',
        ],
      ]) {
        await sim.setForm(body);
        for (const value of values)
          await sim.invalid(
            field,
            value,
            value === '1.5' ? message : undefined,
          );
        await sim.control(field).fill(String(restored));
        await sim.button
          .and(sim.page.locator(':enabled:not([aria-disabled="true"])'))
          .waitFor({ state: 'visible' })
          .catch((cause) => {
            throw new Error(`Fixing ${field.label} should enable Simulate`, {
              cause,
            });
          });
      }
      await sim.success(body);
    },
  ],
  [
    'S06',
    'Unknown product/customer mock 404, stale result cleared, retry after each',
    AMBER,
    async (sim, seed) => {
      const known = fixtureContext(seed);
      await sim.setForm(known);
      await sim.success(known);
      for (const [i, kind] of ['product', 'customer'].entries()) {
        const unknown = fixtureContext(seed, {
          [kind]: `UNKNOWN-${kind.toUpperCase()}-${seed}`,
        });
        const id =
          kind === 'product'
            ? unknown.lineItems[0].productExternalId
            : unknown.customerExternalId;
        const message = `${kind === 'product' ? 'Product' : 'Customer'} with external ID: ${id}`;
        await sim.setForm(unknown);
        await sim.failure(
          unknown,
          httpError(404, message, 'RESOURCE_NOT_FOUND'),
          `${message} [RESOURCE_NOT_FOUND]`,
        );
        await sim.setForm(known);
        await sim.success(known, { executionTimeMs: 8 + i });
      }
    },
  ],
  [
    'S07',
    'Active-match and expired/unmatched fallback fixtures; all four approval badges',
    COBALT,
    async (sim, seed) => {
      for (const [index, approvalState] of APPROVAL_STATES.entries()) {
        const matched = index < 2;
        const body = fixtureContext(seed, {
          product: matched ? 'PRODUCT-MOCK-MATCH' : 'PRODUCT-MOCK-FALLBACK',
        });
        await sim.setForm(body);
        await sim.success(body, {
          approvalState,
          priceSource: matched
            ? 'MOCK_ACTIVE_MATCH'
            : 'MOCK_EXPIRED_OR_UNMATCHED_FALLBACK',
          variant: matched ? 0 : 1,
        });
      }
    },
  ],
  [
    'S08',
    'Identical simulation inputs repeat stable monetary fields; timing varies',
    AMBER,
    async (sim, seed) => {
      const body = fixtureContext(seed, {
        currency: 'GBP',
        region: 'EMEA',
        term: 36,
      });
      await sim.setForm(body);
      const money = ({ net, arr, cells }) => ({ net, arr, cells });
      const first = money(await sim.success(body, { executionTimeMs: 2 }));
      const second = money(await sim.success(body, { executionTimeMs: 3 }));
      assert.deepEqual(second, first);
    },
  ],
  [
    'S09',
    'Explicit Audited execute sends one mocked execute POST and no simulation',
    COBALT,
    async (sim, seed) => {
      const body = fixtureContext(seed);
      await sim.setForm(body);
      await sim.success(body, { audited: true });
    },
  ],
  [
    'R01',
    'Single clears stale totals after mock 503/transport timeout and retries',
    COBALT,
    async (sim, seed) => {
      const body = fixtureContext(seed);
      await sim.setForm(body);
      await sim.success(body);
      await sim.failure(
        body,
        httpError(503, 'Mock pricing unavailable', 'MOCK_UNAVAILABLE'),
        'Mock pricing unavailable [MOCK_UNAVAILABLE]',
      );
      await sim.success(body, { variant: 1 });
      await sim.failure(
        body,
        { status: 0, abort: 'timedout' },
        /Http failure response for .*\/api\/v1\/pricing\/simulate: 0 Unknown Error/,
      );
      await sim.success(body);
    },
  ],
  [
    'R02',
    'Immediate double-click submits exactly once while simulation is held',
    AMBER,
    async (sim, seed) => {
      const body = fixtureContext(seed);
      await sim.setForm(body);
      const { release, reply, requested } = sim.holdSimulation(body);
      try {
        await Promise.all([
          sim.page.waitForRequest(
            (request) =>
              request.url().endsWith(SIMULATE) && request.method() === 'POST',
          ),
          sim.button.dblclick(),
        ]);
        await requested;
        await sim.page
          .getByRole('progressbar', { name: 'Loading', exact: true })
          .waitFor();
        // The second request may already have reached routing, or may still be queued. Check both.
        sim.checkPost(0, body);
        await sim.noPost(async () => {
          assert.equal(
            await sim.button.isDisabled(),
            true,
            'Loading disables Simulate',
          );
          const { x, y, width, height } = await sim.button.boundingBox();
          await sim.page.mouse.dblclick(x + width / 2, y + height / 2);
        });
        sim.checkPost(0, body);
      } finally {
        release();
      }
      await sim.checkResult(reply);
    },
  ],
  [
    'R02-tabs',
    'Switch modes while simulation is held without submitting Bulk; next Single intent renders',
    AMBER,
    async (sim, seed) => {
      const body = fixtureContext(seed);
      await sim.setForm(body);
      const { release, reply } = sim.holdSimulation(body);
      try {
        await sim.button.click();
        await sim.page
          .getByRole('progressbar', { name: 'Loading', exact: true })
          .waitFor();
        await sim.page.getByRole('tab', { name: 'Bulk', exact: true }).click();
        await sim.page.getByTestId('bulk-simulator').waitFor();
        assert.equal(
          await sim.button.count(),
          0,
          'Single action is not present in Bulk',
        );
        assert.equal(await sim.result.getByRole('status').count(), 0);
        await sim.page
          .getByRole('tab', { name: 'Single', exact: true })
          .click();
      } finally {
        release();
      }
      await sim.checkResult(reply);
      sim.checkPost(0, body);
      const latest = fixtureContext(seed, { quantity: 11, currency: 'EUR' });
      await sim.setForm(latest);
      await sim.success(latest, { variant: 1, executionTimeMs: 8 });
    },
  ],
  [
    'R03',
    'Narrow viewport: keyboard mode change, submit and status',
    COBALT,
    async (sim, seed) => {
      const { page, button } = sim;
      const body = fixtureContext(seed);
      await sim.setForm(body);
      const single = page.getByRole('tab', { name: 'Single', exact: true });
      await single.focus();
      await page.keyboard.press('ArrowRight');
      await page.keyboard.press('Enter');
      await page.getByTestId('bulk-simulator').waitFor();
      await page.keyboard.press('ArrowLeft');
      await page.keyboard.press('Enter');
      await sim.control(CUSTOMER).waitFor();
      await single.focus();
      for (const action of [
        page.getByTestId('simulator-compare-link'),
        sim.auditedButton,
      ]) {
        await page.keyboard.press('Shift+Tab');
        assert.ok(await action.evaluate((el) => el === document.activeElement));
      }
      await page.keyboard.press('Shift+Tab');
      assert.equal(
        await button.evaluate((el) => el === document.activeElement),
        true,
        'Single action reachable by keyboard',
      );
      await sim.success(body, { keyboard: true });
    },
  ],
];

/** Run only against a caller-owned static origin. Returns the standard UAT evidence document. */
export async function runSimulatorSingleUat({
  baseUrl,
  engine = 'chromium',
  artifactDir,
  caseIds,
  log = true,
} = {}) {
  const origin = isolatedOrigin(baseUrl);
  assert(
    Object.hasOwn(ENGINES, engine),
    `Unknown Playwright engine: ${engine}`,
  );
  assert(
    !caseIds ||
      (caseIds.length &&
        caseIds.every((id) => CASES.some(([knownId]) => id === knownId))),
    'Unknown or empty case selection',
  );
  const cases = caseIds ? CASES.filter(([id]) => caseIds.includes(id)) : CASES;
  const report = createReport('simulator-single-uat', {
    log,
    write: Boolean(artifactDir),
    dir: artifactDir,
  });
  if (artifactDir) await mkdir(artifactDir, { recursive: true });
  const browser = await ENGINES[engine].launch({ headless: true });
  try {
    for (const [id, detail, seed, test] of cases) {
      const started = Date.now();
      const evidence = {
        seed,
        expectedInputs: [],
        posts: [],
        rendered: [],
        blockedInputs: [],
        violations: [],
      };
      const queue = [];
      const context = await browser.newContext({
        serviceWorkers: 'block',
        locale: 'en-US',
        viewport:
          id === 'R03'
            ? { width: 390, height: 844 }
            : { width: 1400, height: 900 },
      });
      if (artifactDir)
        await context.tracing.start({ screenshots: true, snapshots: true });
      let problem;
      try {
        const sim = await singlePage(context, origin, evidence, queue);
        await test(sim, seed);
        assert.deepEqual(
          evidence.violations,
          [],
          'Every API request must match an explicit mock',
        );
        assert.equal(
          queue.length,
          0,
          'Every queued pricing response must be consumed',
        );
      } catch (err) {
        problem = String(err.stack ?? err).replaceAll(
          origin,
          '<owned-loopback>',
        );
      } finally {
        if (artifactDir) {
          const trace = problem
            ? join(artifactDir, `simulator-single-uat-${id}.zip`)
            : undefined;
          if (trace) evidence.trace = trace;
          await context.tracing.stop(trace ? { path: trace } : undefined);
        }
        await context.close();
      }
      evidence.durationMs = Date.now() - started;
      if (problem) report.fail(id, `${detail}\n${problem}`, { evidence });
      else
        report.pass(
          id,
          `${detail} (${seed}, ${evidence.posts.length} mock POSTs, ${evidence.durationMs} ms)`,
          { evidence },
        );
    }
  } finally {
    await browser.close();
  }
  const summary = {
    engine,
    browserVersion: browser.version(),
    mode: 'mock-ui-only',
  };
  report.finish(summary);
  return report.document(summary);
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  const { values } = parseArgs({
    options: {
      'base-url': { type: 'string' },
      engine: { type: 'string' },
      'artifact-dir': { type: 'string' },
      case: { type: 'string', multiple: true },
    },
  });
  const report = await runSimulatorSingleUat({
    baseUrl: values['base-url'],
    engine: values.engine,
    artifactDir: values['artifact-dir'],
    caseIds: values.case,
  });
  process.exitCode = report.failed ? 1 : 0;
}
