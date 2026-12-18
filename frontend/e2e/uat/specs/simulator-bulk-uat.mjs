import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { isDeepStrictEqual, parseArgs } from 'node:util';
import { pathToFileURL } from 'node:url';
import { chromium, firefox, webkit } from 'playwright';

const BULK = '/api/v1/pricing/simulate/bulk';
const SINGLE = '/api/v1/pricing/simulate';
const API = /^\/api(?:\/|$)/;
const CAP = /More than 50 pricing contexts/;
const MOCK_TIMESTAMP = '2026-01-01T00:00:00Z';
const ENGINES = { chromium, firefox, webkit };
const DEFAULT_CONTEXT = {
  customerExternalId: 'CUST-GOLD-001',
  quoteExternalId: 'Q-SIM-001',
  region: 'NA',
  currency: 'USD',
  durationInMonths: 12,
  subscriptionType: 'NEW',
  lineItems: [
    {
      productExternalId: 'PROD-001',
      lineItemType: 'SAAS_SEAT_NAMED',
      quantity: 5,
    },
  ],
};

function isolatedUrl(baseURL) {
  assert.ok(
    typeof baseURL === 'string' &&
      /^http:\/\/127\.0\.0\.1:\d+\/?$/.test(baseURL),
    'Provide an explicit isolated http://127.0.0.1:<port> base URL.',
  );
  const url = new URL(baseURL);
  assert.ok(
    url.port && !['4200', '8080', '8081'].includes(url.port),
    'Shared service ports are prohibited.',
  );
  return url;
}

function contexts(seed, count, tag) {
  return Array.from({ length: count }, (_, i) => ({
    ...DEFAULT_CONTEXT,
    quoteExternalId: `Q-${tag}-${seed}-${i + 1}`,
    customerExternalId: `C-${tag}-${seed}-${i + 1}`,
    region: ['NA', 'EMEA', 'APAC', 'LATAM'][(seed + i) % 4],
    currency: ['USD', 'EUR', 'GBP'][(seed + i) % 3],
    subscriptionType: ['NEW', 'AMENDMENT', 'RENEWAL'][(seed + i) % 3],
    lineItems: [
      {
        productExternalId: `P-${tag}-${i + 1}`,
        lineItemType: 'SUBSCRIPTION',
        quantity: 1 + ((seed + i) % 9),
        listPriceOverride: 100 + (seed % 97) + i,
      },
    ],
  }));
}

// Deterministic transport fixture, not an oracle for the pricing engine's business rules.
function success(context) {
  const lineResults = context.lineItems.map(
    ({ productExternalId, lineItemType, quantity, listPriceOverride }, i) => {
      const listPrice = listPriceOverride ?? 100 + i;
      const unitPrice = listPrice - 7;
      return {
        productExternalId,
        lineItemType,
        quantity,
        listPrice,
        unitPrice,
        finalPrice: quantity * unitPrice,
      };
    },
  );
  const netPrice = lineResults.reduce((sum, line) => sum + line.finalPrice, 0);
  return {
    success: true,
    lineResults,
    waterfall: { netPrice },
    financialMetrics: { arr: netPrice * 2 },
    approvalState: 'COMPLIANT',
    executionTimeMs: 3,
  };
}

function batch(input, failed = []) {
  return {
    totalRequests: input.length,
    successfulRequests: input.length - failed.length,
    failedRequests: failed.length,
    totalExecutionTimeMs: 7,
    results: input.map((item, i) =>
      failed.includes(i)
        ? {
            success: false,
            errorMessage: `Mock business rejection: ${item.customerExternalId}`,
          }
        : success(item),
    ),
  };
}

function expectedRow(input, result) {
  return [
    input.quoteExternalId,
    input.customerExternalId,
    input.region,
    input.subscriptionType,
    result.success ? 'Success' : 'Failed',
    result.lineResults?.[0]?.productExternalId ??
      input.lineItems[0].productExternalId,
    String(result.waterfall?.netPrice ?? ''),
    String(result.financialMetrics?.arr ?? ''),
    result.approvalState ?? '',
    result.errorMessage ?? '',
  ];
}

function heldResponse() {
  let release;
  const until = new Promise((resolveRelease) => {
    release = resolveRelease;
  });
  return { until, release };
}

async function eventually(read, expected, label, timeout = 3000) {
  const end = Date.now() + timeout;
  let actual;
  do {
    actual = await read();
    if (isDeepStrictEqual(actual, expected)) return;
    await new Promise((done) => setTimeout(done, 40));
  } while (Date.now() < end);
  assert.deepEqual(actual, expected, label);
}

export async function mockNetwork(context, origin, evidence) {
  const replies = [];
  const started = Date.now();
  context.on('requestfinished', (request) => {
    const entry = evidence.requests.find(
      (record) => record.request === request,
    );
    if (entry) entry.finishedMs = Date.now() - started;
  });
  context.on('requestfailed', (request) => {
    const entry = evidence.requests.find(
      (record) => record.request === request,
    );
    if (entry) entry.failure = request.failure()?.errorText;
  });
  await context.route('**/*', async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin) {
      evidence.blockedExternal.push(`${url.origin}${url.pathname}`);
      return route.abort('blockedbyclient');
    }
    if (!API.test(url.pathname) && ['GET', 'HEAD'].includes(request.method()))
      return route.continue();
    const entry = {
      method: request.method(),
      path: url.pathname + url.search,
      sentMs: Date.now() - started,
    };
    Object.defineProperty(entry, 'request', { value: request });
    evidence.requests.push(entry);
    if (entry.method === 'GET' && entry.path === '/api/v1/csrf') {
      entry.status = 204;
      return route.fulfill({
        status: 204,
        headers: { 'set-cookie': 'XSRF-TOKEN=mock-uat; Path=/; SameSite=Lax' },
      });
    }
    if (entry.method === 'POST' && [BULK, SINGLE].includes(entry.path)) {
      entry.input = request.postDataJSON();
      const reply = replies.find(
        (candidate) => candidate.path === entry.path && !candidate.used,
      );
      if (reply) {
        reply.used = true;
        await reply.gate?.until;
        entry.replyMs = Date.now() - started;
        entry.status = reply.abort ?? reply.status ?? 200;
        if (reply.abort) return route.abort(reply.abort);
        entry.response =
          entry.status === 200
            ? { success: true, data: reply.data, timestamp: MOCK_TIMESTAMP }
            : {
                success: false,
                message: 'Mock pricing transport failure',
                errorCode: 'MOCK_PRICING_TRANSPORT',
                timestamp: MOCK_TIMESTAMP,
              };
        return route.fulfill({ status: entry.status, json: entry.response });
      }
    }
    evidence.unexpected.push(`${entry.method} ${entry.path}`);
    entry.status = 501;
    return route.fulfill({
      status: 501,
      json: { success: false, message: 'Unplanned mock request' },
    });
  });
  return {
    reply(path, options) {
      replies.push({ path, ...options });
    },
    pricing() {
      return evidence.requests.filter(({ path }) =>
        [BULK, SINGLE].includes(path),
      );
    },
    release() {
      for (const reply of replies) reply.gate?.release();
    },
  };
}

function ui(page) {
  const bulk = page.getByTestId('bulk-simulator');
  const summary = bulk.getByTestId('bulk-summary');
  const viewport = bulk.getByTestId('bulk-virtual-viewport');
  return {
    page,
    bulk,
    summary,
    viewport,
    input: bulk.getByTestId('bulk-json-input'),
    submit: bulk.getByTestId('bulk-simulate'),
    download: bulk.getByTestId('bulk-download-results'),
    copy: bulk.getByTestId('bulk-copy-results'),
    alert: bulk.getByRole('alert'),
    loading: page.getByRole('progressbar', { name: 'Loading' }),
    cap: bulk.getByRole('status').filter({ hasText: CAP }),
    rows: viewport.locator('tbody tr'),
    single: page.getByTestId('simulator-simulate'),
    singleStatus: page.getByRole('status').filter({
      hasText: 'Simulation OK — not audited — approval COMPLIANT · 3 ms',
    }),
    tab: (name) => page.getByRole('tab', { name, exact: true }),
  };
}

export async function assertRequest(net, position, path, body) {
  await eventually(
    () => net.pricing().length >= position + 1,
    true,
    `Request ${position + 1}: ${path}`,
  );
  const { method, path: actualPath, input } = net.pricing()[position];
  assert.deepEqual(
    { method, path: actualPath, input },
    { method: 'POST', path, input: body },
  );
}

function summaryText(expected) {
  return [
    `Total requests: ${expected.totalRequests}`,
    `Successful requests: ${expected.successfulRequests}`,
    `Failed requests: ${expected.failedRequests}`,
    `Total execution time: ${expected.totalExecutionTimeMs} ms`,
  ];
}

async function assertSummary(view, expected) {
  await eventually(
    () => view.summary.locator('p').allTextContents(),
    summaryText(expected),
    'Bulk summary for the current request',
  );
}

async function assertCleared(view) {
  for (const locator of [
    view.summary,
    view.download,
    view.copy,
    view.viewport,
  ]) {
    assert.equal(
      await locator.count(),
      0,
      'Request failure or invalid input must clear stale totals, export, and rows',
    );
  }
}

async function sendBulk(
  view,
  net,
  input,
  reply,
  { position = 0, entry = 'array' } = {},
) {
  net.reply(BULK, reply);
  const raw = JSON.stringify(entry === 'array' ? input : { contexts: input });
  if (entry === 'upload') {
    await view.bulk.getByTestId('bulk-file-input').setInputFiles({
      name: 'synthetic-contexts.json',
      mimeType: 'application/json',
      buffer: Buffer.from(raw),
    });
    await eventually(
      () => view.input.inputValue(),
      raw,
      'Valid uploaded wrapper appears in the editor',
    );
  } else {
    await view.input.fill(raw);
  }
  await view.submit.click();
  await assertRequest(net, position, BULK, { contexts: input });
}

async function readDownload(view, keyboard = false) {
  const [file] = await Promise.all([
    view.page.waitForEvent('download', { timeout: 4000 }),
    keyboard ? view.page.keyboard.press('Enter') : view.download.click(),
  ]);
  assert.equal(
    file.suggestedFilename(),
    'bulk-pricing-simulation-results.json',
  );
  return JSON.parse(await readFile(await file.path(), 'utf8'));
}

async function assertRows(view, input, response, indices) {
  for (const index of indices) {
    const expected = expectedRow(input[index], response.results[index]);
    const row = view.rows.filter({
      has: view.page.getByRole('cell', { name: expected[1], exact: true }),
    });
    await eventually(
      async () =>
        (await row.locator('td').allTextContents()).map((text) => text.trim()),
      expected,
      `Bulk columns match input/result at index ${index}: ${expected[1]}`,
    );
  }
}

async function scrollTo(view, end) {
  await view.viewport.evaluate((node, atEnd) => {
    node.scrollTop = atEnd ? node.scrollHeight : 0;
  }, end);
}

const cases = [
  ['B01', 'array', (args) => accepted(args, 2, 'array')],
  ['B01', 'wrapper', (args) => accepted(args, 2, 'wrapper')],
  ['B01', 'upload-wrapper', (args) => accepted(args, 2, 'upload')],
  ['B02', 'invalid-no-post', invalidInputs],
  ...[2, 49, 50, 51, 200].map((count) => [
    'B03',
    `count-${count}`,
    (args) => accepted(args, count, 'array'),
  ]),
  ['B04', 'all-pass', (args) => isolation(args, [])],
  ['B04', 'all-business-fail', (args) => isolation(args, [0, 1, 2, 3, 4])],
  ['B05', 'mixed-first-middle-last', (args) => isolation(args, [0, 2, 4])],
  ['B05', 'duplicate-quote-scroll', duplicateQuotes],
  ['B06', 'equivalent-single-bulk-multiple-lines', equivalent],
  ['R01', 'http-422', (args) => transportFailure(args, { status: 422 })],
  ['R01', 'http-503', (args) => transportFailure(args, { status: 503 })],
  [
    'R01',
    'network-timeout',
    (args) => transportFailure(args, { abort: 'timedout' }),
  ],
  ['R02', 'late-overlap', overlap],
  ['R02', 'repeated-click', repeatedClick],
  ['R03', 'switch-tabs-pending', switchTabs],
  ['R03', 'desktop-keyboard', (args) => keyboardJourney(args, false)],
  ['R03', 'narrow-keyboard', (args) => keyboardJourney(args, true)],
];

async function accepted({ view, net, seed, fixture }, count, entry) {
  const input = contexts(seed, count, 'BOUNDARY');
  const response = batch(input);
  fixture.input = input;
  await sendBulk(view, net, input, { data: response }, { entry });
  await assertSummary(view, response);
  assert.equal(
    await view.cap.count(),
    Number(count > 50),
    'The cap warns only above 50, without blocking dispatch',
  );
  await assertRows(view, input, response, [0]);
  await scrollTo(view, true);
  await assertRows(view, input, response, [count - 1]);
  const last = view.rows.filter({
    has: view.page.getByRole('cell', {
      name: input.at(-1).customerExternalId,
      exact: true,
    }),
  });
  const visible = await last.evaluate((element) => {
    const row = element.getBoundingClientRect();
    const viewport = element
      .closest('cdk-virtual-scroll-viewport')
      .getBoundingClientRect();
    return row.top < viewport.bottom && row.bottom > viewport.top;
  });
  assert.ok(
    visible,
    'Last virtual row intersects the visible scroller at the scroll end',
  );
  assert.deepEqual(
    await readDownload(view),
    response,
    'Download contains all results in submitted order',
  );
  assert.equal(net.pricing().length, 1, 'Exactly one Bulk POST');
}

async function invalidInputs({ view, net, seed, fixture }) {
  const input = contexts(seed, 2, 'INVALID');
  const response = batch(input);
  const examples = [
    ['malformed', '{"contexts":', 'Invalid JSON'],
    ['blank', '  ', 'Invalid JSON'],
    [
      'plain object',
      JSON.stringify(input[0]),
      'At least 2 pricing contexts are required.',
    ],
    ['null', 'null', 'Invalid JSON'],
    [
      'one item',
      JSON.stringify(input.slice(0, 1)),
      'At least 2 pricing contexts are required.',
    ],
  ];
  fixture.examples = examples;
  for (const [i, [label, raw, message]] of examples.entries()) {
    await sendBulk(view, net, input, { data: response }, { position: i });
    await assertSummary(view, response);
    await view.input.fill(raw);
    await view.submit.click();
    await eventually(
      () => view.alert.allTextContents(),
      [message],
      `${label} validation`,
    );
    await assertCleared(view);
    assert.equal(net.pricing().length, i + 1, `${label} sends no request`);
  }
}

async function isolation({ view, net, seed, fixture }, failed) {
  const input = contexts(seed, 5, 'ISOLATION');
  const response = batch(input, failed);
  Object.assign(fixture, { input, failed });
  await sendBulk(view, net, input, { data: response });
  await assertSummary(view, response);
  await assertRows(view, input, response, [0, 1, 2, 3, 4]);
  assert.deepEqual(
    await readDownload(view),
    response,
    'Both successful and failed business results retain order',
  );
  assert.equal(
    await view.alert.count(),
    0,
    'Business failures are per-context, not a transport failure',
  );
  assert.equal(net.pricing().length, 1);
}

async function duplicateQuotes({ view, net, seed, fixture }) {
  const input = contexts(seed, 51, 'DUP');
  const positions = [0, 1, 25, 49, 50];
  for (const index of positions) input[index].quoteExternalId = 'Q-SAME';
  const failed = [0, 25, 50];
  const response = batch(input, failed);
  Object.assign(fixture, { input, duplicatePositions: positions, failed });
  for (let attempt = 0; attempt < 2; attempt++) {
    await sendBulk(view, net, input, { data: response }, { position: attempt });
    await assertSummary(view, response);
    await scrollTo(view, false);
    await assertRows(view, input, response, [0, 1]);
    await view.viewport.evaluate((node) => {
      node.scrollTop = (node.scrollHeight - node.clientHeight) / 2;
    });
    await assertRows(view, input, response, [25]);
    await scrollTo(view, true);
    await assertRows(view, input, response, [49, 50]);
    await scrollTo(view, false);
    await assertRows(view, input, response, [0, 1]);
    assert.deepEqual(
      await readDownload(view),
      response,
      'Duplicate quote IDs do not merge export results',
    );
  }
  assert.equal(net.pricing().length, 2);
}

async function equivalent({ view, net, seed, fixture }) {
  const [multi] = contexts(seed, 1, 'MULTI');
  multi.lineItems.push({
    productExternalId: 'P-ADDON',
    lineItemType: 'SUBSCRIPTION',
    quantity: 3,
  });
  const input = [DEFAULT_CONTEXT, multi];
  const response = batch(input);
  fixture.input = input;
  net.reply(SINGLE, { data: response.results[0] });
  await view.single.click();
  await assertRequest(net, 0, SINGLE, DEFAULT_CONTEXT);
  await view.singleStatus.waitFor();
  const money = (amount) =>
    new Intl.NumberFormat('en-US', {
      style: 'currency',
      currency: DEFAULT_CONTEXT.currency,
    }).format(amount);
  const line = response.results[0].lineResults[0];
  await eventually(
    () =>
      view.page
        .locator('.line-table tbody td')
        .allTextContents()
        .then((cells) => cells.map((cell) => cell.trim())),
    [
      line.productExternalId,
      String(line.quantity),
      money(line.listPrice),
      money(line.unitPrice),
      money(line.finalPrice),
    ],
    'Equivalent Single line displays USD and deterministic mock prices',
  );
  await eventually(
    () =>
      view.page
        .locator('.metric-value')
        .allTextContents()
        .then((values) => values.slice(0, 2).map((text) => text.trim())),
    [
      money(response.results[0].waterfall.netPrice),
      money(response.results[0].financialMetrics.arr),
    ],
    'Single Net and ARR',
  );
  await view.tab('Bulk').click();
  await sendBulk(view, net, input, { data: response }, { position: 1 });
  await assertSummary(view, response);
  await assertRows(view, input, response, [0, 1]);
  assert.deepEqual(
    await readDownload(view),
    response,
    'Bulk exports both lines for the second context and the equivalent Single result',
  );
  assert.equal(net.pricing().length, 2);
}

async function transportFailure({ view, net, seed, fixture }, failure) {
  const baseline = contexts(seed, 2, 'BASE');
  const retry = contexts(seed, 3, 'RETRY');
  Object.assign(fixture, { baseline, retry, failure });
  await sendBulk(view, net, baseline, { data: batch(baseline) });
  await assertSummary(view, batch(baseline));
  const pending = heldResponse();
  await sendBulk(
    view,
    net,
    retry,
    { ...failure, gate: pending },
    { position: 1 },
  );
  await view.loading.waitFor({ state: 'visible' });
  pending.release();
  await eventually(
    () => view.alert.allTextContents(),
    [
      failure.abort
        ? `Bulk simulation failed (network error): Http failure response for ${BULK}: 0 Unknown Error`
        : `Bulk simulation failed (HTTP ${failure.status}, MOCK_PRICING_TRANSPORT): Mock pricing transport failure`,
    ],
    'Transport failure is visible',
  );
  await view.loading.waitFor({ state: 'hidden' });
  await assertCleared(view);
  assert.equal(
    await view.submit.isEnabled(),
    true,
    'Control recovers after request failure',
  );
  await sendBulk(view, net, retry, { data: batch(retry) }, { position: 2 });
  await assertSummary(view, batch(retry));
  await view.loading.waitFor({ state: 'hidden' });
  assert.equal(await view.alert.count(), 0, 'Retry clears transport error');
  assert.equal(net.pricing().length, 3);
}

async function overlap({ view, net, seed, fixture }) {
  const older = contexts(seed, 2, 'OLDER');
  const newer = contexts(seed, 3, 'NEWER');
  const first = heldResponse();
  const second = heldResponse();
  Object.assign(fixture, { older, newer, releaseOrder: ['newer', 'older'] });
  await sendBulk(view, net, older, { data: batch(older), gate: first });
  await view.loading.waitFor({ state: 'visible' });
  await view.input.fill(JSON.stringify(newer));
  if (!(await view.submit.isEnabled())) {
    fixture.pendingPolicy = 'submit disabled';
    first.release();
    await assertSummary(view, batch(older));
    await sendBulk(view, net, newer, { data: batch(newer) }, { position: 1 });
  } else {
    fixture.pendingPolicy = 'overlap allowed';
    await sendBulk(
      view,
      net,
      newer,
      { data: batch(newer), gate: second },
      { position: 1 },
    );
    second.release();
    await assertSummary(view, batch(newer));
    first.release();
    await eventually(
      () =>
        net.pricing()[0].finishedMs !== undefined || !!net.pricing()[0].failure,
      true,
      'Older request settles after the newer request',
    );
  }
  await view.loading.waitFor({ state: 'hidden' });
  const current = batch(newer);
  const observed = {
    summary: await view.summary.locator('p').allTextContents(),
    customers: (
      await view.rows.locator('td:nth-child(2)').allTextContents()
    ).map((text) => text.trim()),
    export: await readDownload(view),
  };
  fixture.afterLateResponse = observed;
  assert.deepEqual(
    observed,
    {
      summary: summaryText(current),
      customers: newer.map(({ customerExternalId }) => customerExternalId),
      export: current,
    },
    'A late older response must not replace the newest summary, rows, or export',
  );
  assert.equal(net.pricing().length, 2);
}

async function repeatedClick({ view, net, seed, fixture }) {
  const input = contexts(seed, 2, 'REPEAT');
  const response = batch(input);
  const first = heldResponse();
  fixture.input = input;
  await sendBulk(view, net, input, { data: response, gate: first });
  net.reply(BULK, { data: response });
  const enabled = await view.submit.isEnabled();
  fixture.submitEnabledWhilePending = enabled;
  if (enabled) {
    await view.submit.click();
    await assertRequest(net, 1, BULK, { contexts: input });
  }
  first.release();
  await eventually(
    () =>
      net
        .pricing()
        .filter((entry) => entry.finishedMs !== undefined || !!entry.failure)
        .length,
    enabled ? 2 : 1,
    'Every dispatched repeated request settles',
  );
  await assertSummary(view, response);
  await assertRows(view, input, response, [0, 1]);
  assert.equal(
    await view.submit.isEnabled(),
    true,
    'Control is usable after pending request(s)',
  );
  assert.equal(net.pricing().length, enabled ? 2 : 1);
}

async function switchTabs({ view, net, seed, fixture }) {
  const input = contexts(seed, 2, 'SWITCH');
  const first = heldResponse();
  const second = heldResponse();
  fixture.input = input;
  await sendBulk(view, net, input, { data: batch(input), gate: first });
  await view.tab('Single').click();
  net.reply(SINGLE, { data: success(DEFAULT_CONTEXT), gate: second });
  await view.single.click();
  await assertRequest(net, 1, SINGLE, DEFAULT_CONTEXT);
  await eventually(
    () => view.single.isDisabled(),
    true,
    'Single blocks repeated submit while pending',
  );
  await view.tab('Bulk').click();
  second.release();
  await eventually(
    () => net.pricing()[1].finishedMs !== undefined,
    true,
    'Single settles on Bulk tab',
  );
  assert.equal(
    await view.single.count(),
    0,
    'A late Single result does not change selected mode',
  );
  first.release();
  await eventually(
    () => net.pricing()[0].finishedMs !== undefined,
    true,
    'Bulk settles independently',
  );
  await view.tab('Single').click();
  await view.singleStatus.waitFor();
  assert.equal(await view.single.isEnabled(), true);
  assert.equal(
    await view.summary.count(),
    0,
    'Bulk totals never appear under Single',
  );
  await view.tab('Bulk').click();
  const retry = contexts(seed, 3, 'AFTER-SWITCH');
  await sendBulk(view, net, retry, { data: batch(retry) }, { position: 2 });
  await assertSummary(view, batch(retry));
  assert.equal(net.pricing().length, 3);
}

async function keyboardJourney({ view, net, seed, fixture }, narrow) {
  const input = contexts(seed, 2, 'KEY');
  fixture.input = input;
  if (narrow) await view.page.setViewportSize({ width: 390, height: 844 });
  await view.tab('Single').focus();
  await view.page.keyboard.press('ArrowRight');
  assert.equal(
    await view.tab('Bulk').evaluate((el) => document.activeElement === el),
    true,
    'Arrow key moves tab focus to Bulk',
  );
  await view.page.keyboard.press('Enter');
  await view.input.waitFor();
  // Begin at the edit control; all subsequent actions use keyboard navigation and activation.
  await view.input.focus();
  await view.page.keyboard.insertText('{');
  await view.page.keyboard.press('Tab');
  assert.equal(
    await view.submit.evaluate((el) => document.activeElement === el),
    true,
    'Tab moves from editor to submit',
  );
  await view.page.keyboard.press('Enter');
  await eventually(
    () => view.alert.allTextContents(),
    ['Invalid JSON'],
    'Keyboard activation exposes the alert',
  );
  assert.equal(net.pricing().length, 0);
  await view.page.keyboard.press('Shift+Tab');
  assert.equal(
    await view.input.evaluate((el) => document.activeElement === el),
    true,
    'Shift+Tab returns to editor',
  );
  await view.page.keyboard.press('Control+a');
  await view.page.keyboard.insertText(JSON.stringify(input));
  net.reply(BULK, { data: batch(input) });
  await view.page.keyboard.press('Tab');
  await view.page.keyboard.press('Enter');
  await assertRequest(net, 0, BULK, { contexts: input });
  await assertSummary(view, batch(input));
  await view.page.keyboard.press('Tab'); // Load sample
  await view.page.keyboard.press('Tab'); // Upload JSON
  await view.page.keyboard.press('Tab'); // Download
  assert.equal(
    await view.download.evaluate((el) => document.activeElement === el),
    true,
    'Download receives keyboard focus',
  );
  assert.deepEqual(await readDownload(view, true), batch(input));
  await view.page.keyboard.press('Tab');
  assert.equal(
    await view.copy.evaluate((el) => el.contains(document.activeElement)),
    true,
    'Copy is keyboard reachable',
  );
  const clipping = await view.bulk.evaluate((section) => {
    const columns = [...section.querySelectorAll('[role=columnheader]')];
    const table = section.querySelector('[data-testid=data-table]');
    const tableBounds = table.getBoundingClientRect();
    return {
      headers: columns
        .filter(
          (header) =>
            header.getBoundingClientRect().right > tableBounds.right + 1,
        )
        .map((header) => header.textContent.trim()),
      overflowX: getComputedStyle(table).overflowX,
    };
  });
  fixture.columnVisibility = clipping;
  // A horizontally scrollable grid is valid; a clipped header with no user scrolling is not.
  assert.ok(
    !clipping.headers.length || ['auto', 'scroll'].includes(clipping.overflowX),
    `Result headers unreachable at ${narrow ? '390px' : 'desktop'}: ${JSON.stringify(clipping)}`,
  );
  assert.equal(net.pricing().length, 1);
}

/** Execute mock-only browser scenarios. Each scenario gets a fresh context with no network passthrough for any API. */
export async function runSimulatorBulkUat({
  baseURL,
  engine = 'chromium',
  seed,
  artifactsDir,
  onCase,
} = {}) {
  const origin = isolatedUrl(baseURL).origin;
  assert.ok(
    Object.hasOwn(ENGINES, engine),
    `Unknown Playwright engine: ${engine}`,
  );
  assert.ok(
    Number.isSafeInteger(seed) && seed >= 0,
    'Provide a non-negative integer fixture seed.',
  );
  assert.ok(
    artifactsDir,
    'Provide an artifact directory for case receipts and failure traces.',
  );
  const directory = resolve(artifactsDir, `${engine}-${seed}`);
  await mkdir(directory, { recursive: true });
  const results = [];
  const browser = await ENGINES[engine].launch();
  try {
    for (const [id, scenario, exercise] of cases) {
      const name = `${id}-${scenario}`;
      const evidence = {
        id,
        scenario,
        seed,
        engine,
        browserVersion: browser.version(),
        startedAt: new Date().toISOString(),
        fixture: {},
        requests: [],
        unexpected: [],
        blockedExternal: [],
        pageErrors: [],
      };
      const context = await browser.newContext({
        viewport: { width: 1440, height: 1000 },
        acceptDownloads: true,
        serviceWorkers: 'block',
      });
      const net = await mockNetwork(context, origin, evidence);
      const page = await context.newPage();
      page.setDefaultTimeout(5000);
      page.on('pageerror', (error) => evidence.pageErrors.push(error.message));
      await context.tracing.start({
        screenshots: true,
        snapshots: true,
        sources: false,
      });
      const view = ui(page);
      try {
        await page.goto(`${origin}/pricing/simulator`);
        await view.tab('Single').waitFor();
        if (id !== 'B06' && !scenario.endsWith('-keyboard'))
          await view.tab('Bulk').click();
        await exercise({ view, net, seed, fixture: evidence.fixture });
        assert.deepEqual(
          evidence.requests.filter(({ path }) =>
            path.startsWith('/api/v1/pricing/audit'),
          ),
          [],
          'Mock proof: browser does not request an audit endpoint (not backend persistence proof)',
        );
        assert.deepEqual(
          evidence.unexpected,
          [],
          'All API paths are explicitly mocked',
        );
        assert.deepEqual(
          evidence.pageErrors,
          [],
          'No uncaught browser exceptions',
        );
        evidence.outcome = 'passed';
        await context.tracing.stop();
      } catch (error) {
        evidence.outcome = 'failed';
        evidence.error = {
          name: error.name,
          message: error.message,
          stack: error.stack,
        };
        evidence.trace = join(directory, `${name}.zip`);
        await context.tracing.stop({ path: evidence.trace });
      } finally {
        net.release();
        await context.close();
      }
      evidence.receipt = join(directory, `${name}.json`);
      await writeFile(
        evidence.receipt,
        `${JSON.stringify(evidence, null, 2)}\n`,
      );
      const row = {
        id,
        scenario,
        outcome: evidence.outcome,
        receipt: evidence.receipt,
        trace: evidence.trace,
      };
      results.push(row);
      await onCase?.(row);
    }
  } finally {
    await browser.close();
  }
  await writeFile(
    join(directory, 'matrix.json'),
    `${JSON.stringify(results, null, 2)}\n`,
  );
  return results;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(resolve(process.argv[1])).href
) {
  const { values } = parseArgs({
    options: {
      'base-url': { type: 'string' },
      engine: { type: 'string', default: 'chromium' },
      seed: { type: 'string' },
      artifacts: {
        type: 'string',
        default: join(tmpdir(), 'simulator-bulk-uat'),
      },
    },
  });
  const matrix = await runSimulatorBulkUat({
    baseURL: values['base-url'],
    engine: values.engine,
    seed: values.seed?.length ? Number(values.seed) : undefined,
    artifactsDir: values.artifacts,
    onCase: ({ id, scenario, outcome, receipt }) =>
      console.log(`${outcome} ${id} ${scenario} ${receipt}`),
  });
  process.exitCode = matrix.some(({ outcome }) => outcome !== 'passed') ? 1 : 0;
}
