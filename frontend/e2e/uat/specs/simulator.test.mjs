/** Offline checks for the simulator spec's bulk helpers. Run with: npm run e2e:test */
import test from 'node:test';
import assert from 'node:assert/strict';
import { BULK_CASES, MOCK_FAIL_PREFIX, bulkContext, bulkContexts, mockBulkResponse, installBulkMocks, runBulkSuite, page } from './simulator.mjs';

test('the page spec still validates', () => {
  assert.equal(page.id, 'simulator');
});

test('bulk case ids are unique and cover B01-B06', () => {
  const ids = BULK_CASES.map((c) => c.id);
  assert.equal(new Set(ids).size, ids.length);
  for (const group of ['B01', 'B02', 'B03', 'B04', 'B05', 'B06']) {
    assert.ok(ids.some((id) => id.startsWith(group)), `no case for ${group}`);
  }
});

test('every case input yields text or an upload, and alert cases expect no POST', () => {
  for (const c of BULK_CASES) {
    const input = c.input();
    assert.ok(typeof input === 'string' || typeof input?.upload === 'string', c.id);
    if (c.alert) assert.equal(c.posts, 0, `${c.id}: an alert case must send no POST`);
    else assert.equal(c.posts, 1, c.id);
  }
});

test('valid cases only send contexts the component would accept', () => {
  for (const c of BULK_CASES.filter((x) => x.posts === 1)) {
    const input = c.input();
    const parsed = JSON.parse(typeof input === 'string' ? input : input.upload);
    const contexts = Array.isArray(parsed) ? parsed : parsed.contexts;
    assert.ok(contexts.length >= 2, c.id);
    for (const ctx of contexts) assert.ok(ctx && Array.isArray(ctx.lineItems) && ctx.lineItems.length > 0, c.id);
  }
});

test('mock backend keeps result i with context i, including duplicate ids', () => {
  const contexts = [bulkContext(1), bulkContext(2, { customerExternalId: `${MOCK_FAIL_PREFIX}-2` }), bulkContext(3)]
    .map((c) => ({ ...c, quoteExternalId: 'Q-DUP' }));
  const response = mockBulkResponse(contexts);
  assert.deepEqual([response.totalRequests, response.successfulRequests, response.failedRequests], [3, 2, 1]);
  assert.deepEqual(response.results.map((r) => r.success), [true, false, true]);
  assert.equal(response.results[0].waterfall.netPrice, 1001);
  assert.equal(response.results[2].waterfall.netPrice, 1003);
  assert.match(response.results[1].errorMessage, /context 2/);
});

test('mock backend scales to the 200-context case', () => {
  assert.equal(mockBulkResponse(bulkContexts(200)).results.length, 200);
});

test('runBulkSuite refuses to run unless mock mode is explicit', async () => {
  await assert.rejects(runBulkSuite({}, { base: 'http://localhost:4200' }), /mock-mode only/);
  await assert.rejects(runBulkSuite({}, { base: 'http://localhost:4200', mock: false }), /mock-mode only/);
});

test('the simulator descriptor keeps the shared field positions and display labels', () => {
  const { fields } = page.forms[0];
  assert.equal(fields.length, 8);
  assert.equal(fields[6].label, 'Term (months)');
  assert.deepEqual(fields[4].options[0], { label: 'North America', value: 'NA' });
  assert.match(page.subtitle, /\/simulate does not persist/);
  assert.deepEqual(page.actions.map((action) => action.name), ['Simulate', 'Audited execute']);
});

const single = {
  customerExternalId: 'CUST-GOLD-001', quoteExternalId: 'Q-SIM-001',
  region: 'NA', currency: 'USD', durationInMonths: 12, subscriptionType: 'NEW',
  lineItems: [{ productExternalId: 'PROD-001', lineItemType: 'SAAS_SEAT_NAMED', quantity: 5 }],
};
const simulate = '/api/v1/pricing/simulate';
const execute = '/api/v1/pricing/execute';
const bulk = '/api/v1/pricing/simulate/bulk';
const simulated = 'Simulation OK — not audited — approval APPROVED · 12 ms';
const audited = 'Audited execute OK — approval APPROVED · 12 ms';

// Exercise the Playwright handler without opening a browser or sending an HTTP request.
async function mockApi() {
  const base = 'http://127.0.0.1:14171';
  let handle;
  const calls = await installBulkMocks({
    context: () => ({ addCookies() {} }),
    route: (_, handler) => { handle = handler; },
  }, base);
  const request = (path, body = single, method = 'POST') => handle({
    request: () => ({
      method: () => method, url: () => base + path,
      postDataJSON: () => typeof body === 'string' ? JSON.parse(body) : body,
    }),
    fulfill: (reply) => JSON.parse(reply.body),
    abort: () => 'aborted',
  });
  return { calls, request };
}

test('B06 checks one non-audited simulation and a separate audited action with the exact payload', async () => {
  const { calls, request } = await mockApi();
  const reply = await request(simulate);
  assert.equal(reply.success, true);
  assert.equal(reply.lineResults[0].quantity, 5);
  assert.equal(calls.execute, 0);
  assert.equal(calls.bulk.length, 0);
  calls.verifySingle('simulate', simulated);
  assert.equal((await request(execute)).success, true);
  assert.equal(calls.execute, 1);
  calls.verifySingle('execute', audited);
});

test('B06 rejects duplicate, misrouted and malformed requests and a misleading status', async () => {
  const { calls, request } = await mockApi();
  for (const urls of [[], [execute], [simulate, simulate], [simulate, execute], [simulate, bulk]]) {
    for (const path of urls) await request(path, path === bulk ? { contexts: bulkContexts(2) } : single);
    assert.throws(() => calls.verifySingle('simulate', simulated), /POST/);
  }
  await request(simulate, { ...single, durationInMonths: 36 });
  assert.throws(() => calls.verifySingle('simulate', simulated), /payload/);
  await request(simulate);
  assert.throws(() => calls.verifySingle('simulate', audited), /status/);
  await request(simulate);
  assert.throws(() => calls.verifySingle('execute', audited), /POST/);
});

test('bulk verifies ordered contexts, blocked inputs and unexpected writes before the next case', async () => {
  const { calls, request } = await mockApi();
  const contexts = bulkContexts(2);
  calls.verifyBulk(null);
  assert.deepEqual(await request(bulk, { contexts }), mockBulkResponse(contexts));
  calls.verifyBulk(contexts);
  await request(bulk, { contexts });
  assert.throws(() => calls.verifyBulk(contexts.toReversed()), /payload/);
  await request(execute);
  assert.throws(() => calls.verifyBulk(null), /POST/);
  for (const [url, method] of [[simulate, 'PUT'], [execute + '?extra=true', 'POST'], ['/api/unexpected', 'POST']]) {
    assert.equal(await request(url, {}, method), 'aborted');
    assert.throws(() => calls.verifyBulk(null), /unexpected/i);
  }
});

test('malformed JSON and invalid bulk envelopes are intercepted and still count as requests', async () => {
  const { calls, request } = await mockApi();
  for (const [path, payload] of [[simulate, '{bad'], [bulk, single]]) {
    assert.equal(await request(path, payload), 'aborted');
    assert.throws(() => calls.verifyBulk(null), /POST/);
  }
});
