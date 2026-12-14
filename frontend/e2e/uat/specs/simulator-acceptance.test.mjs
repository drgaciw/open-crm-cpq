/** Offline checks for the single-simulator acceptance contract. No browser and no live service. */
import test from 'node:test';
import assert from 'node:assert/strict';
import {
  ACCEPTANCE_CASES,
  COMPARE_PATH,
  DEFAULT_LINE_TYPE,
  EXECUTE_ENDPOINT,
  PRICE_BOOK_REGIONS,
  SIMULATE_ENDPOINT,
  TERM_MONTHS,
  classifyApiCall,
  handleSyntheticApi,
  runSimulatorAcceptance,
  pageSimulateBody,
  syntheticSimulateResult,
  syntheticSingleContext,
} from './simulator-acceptance.mjs';

test('synthetic context is a named seat on a 12 month DEMO-NA term', () => {
  const context = syntheticSingleContext();
  assert.equal(context.region, 'DEMO-NA');
  assert.equal(context.durationInMonths, TERM_MONTHS);
  assert.equal(context.lineItems[0].lineItemType, DEFAULT_LINE_TYPE);
  assert.equal(DEFAULT_LINE_TYPE, 'SAAS_SEAT_NAMED');
  assert.equal(context.lineItems[0].quantity, 100);
  assert.equal(context.quoteExternalId, 'Q-SIM-SYN-001');
  assert.ok(PRICE_BOOK_REGIONS.includes('DEMO-NA'));
  const posted = pageSimulateBody();
  assert.equal(posted.quoteExternalId, 'Q-SIM-001');
  assert.equal(posted.region, 'DEMO-NA');
  assert.equal(posted.durationInMonths, 12);
  assert.equal(posted.lineItems[0].lineItemType, 'SAAS_SEAT_NAMED');
  assert.notEqual(posted.quoteExternalId, context.quoteExternalId);
});

test('synthetic result echoes the submitted line and stays deterministic', () => {
  const context = syntheticSingleContext();
  const first = syntheticSimulateResult(context);
  const second = syntheticSimulateResult(context);
  assert.deepEqual(first, second);
  assert.equal(first.success, true);
  assert.equal(first.lineResults[0].lineItemType, 'SAAS_SEAT_NAMED');
  assert.equal(first.lineResults[0].quantity, 100);
  assert.equal(first.waterfall.netPrice, first.lineResults[0].finalPrice);
  assert.equal(first.explanationCodes[0], 'SYNTHETIC_SIMULATE');
});

test('only the non-persisting simulate POST is allowed', () => {
  assert.equal(classifyApiCall('POST', SIMULATE_ENDPOINT), 'simulate');
  assert.equal(classifyApiCall('post', SIMULATE_ENDPOINT), 'simulate');
  assert.equal(classifyApiCall('GET', '/api/v1/csrf'), 'read');
  assert.equal(classifyApiCall('POST', EXECUTE_ENDPOINT), 'reject');
  assert.equal(classifyApiCall('POST', '/api/v1/pricing/simulate/bulk'), 'reject');
  assert.equal(classifyApiCall('PUT', SIMULATE_ENDPOINT), 'reject');
  assert.equal(classifyApiCall('PATCH', '/api/v1/quotes/1'), 'reject');
  assert.equal(classifyApiCall('DELETE', '/api/v1/price-books/1'), 'reject');
});

test('acceptance cases cover simulate, the labeled execute control, and the rule-sets link', () => {
  const ids = ACCEPTANCE_CASES.map((item) => item.id);
  assert.deepEqual(ids, ['S01.simulate', 'S02.execute-labeled', 'S03.rule-sets-link']);
  assert.equal(ACCEPTANCE_CASES[0].action, 'simulate');
  assert.equal(ACCEPTANCE_CASES[1].action, 'inspect-execute');
  assert.equal(ACCEPTANCE_CASES[2].href, COMPARE_PATH);
  assert.equal(COMPARE_PATH, '/rule-sets');
});

test('simulate is answered from the fixture and every other write is aborted', async () => {
  const calls = { simulate: [], reads: [], rejected: [] };
  const aborted = [];
  const fulfilled = [];
  const routeFor = (method, url, body) => ({
    request: () => ({
      method: () => method,
      url: () => url,
      postDataJSON: () => body,
    }),
    abort: () => aborted.push(`${method} ${new URL(url).pathname}`),
    fulfill: (payload) => fulfilled.push(payload),
    continue: () => {
      throw new Error('forwarded to network');
    },
  });
  const context = syntheticSingleContext();
  await handleSyntheticApi(
    routeFor('POST', 'http://127.0.0.1:14171/api/v1/pricing/simulate', context),
    calls,
  );
  await handleSyntheticApi(
    routeFor('POST', 'http://127.0.0.1:14171/api/v1/pricing/execute', context),
    calls,
  );
  await handleSyntheticApi(
    routeFor('GET', 'http://127.0.0.1:14171/api/v1/csrf'),
    calls,
  );

  assert.equal(calls.simulate.length, 1);
  assert.deepEqual(calls.rejected, ['POST /api/v1/pricing/execute']);
  assert.deepEqual(aborted, ['POST /api/v1/pricing/execute']);
  assert.equal(fulfilled.length, 2);
  assert.equal(JSON.parse(fulfilled[0].body).lineResults[0].lineItemType, 'SAAS_SEAT_NAMED');
  assert.equal(JSON.parse(fulfilled[0].body).explanationCodes[0], 'SYNTHETIC_SIMULATE');
  assert.deepEqual(calls.reads, ['GET /api/v1/csrf']);
});

test('the runner refuses anything except an explicit synthetic mock', async () => {
  await assert.rejects(
    runSimulatorAcceptance({}, { base: 'http://127.0.0.1:14171' }),
    /synthetic mock only/,
  );
  await assert.rejects(
    runSimulatorAcceptance({}, { base: 'http://127.0.0.1:14171', mock: false }),
    /synthetic mock only/,
  );
  await assert.rejects(
    runSimulatorAcceptance({}, { base: 'http://127.0.0.1:8080', mock: true }),
    /live service port/,
  );
  await assert.rejects(
    runSimulatorAcceptance({}, { base: 'http://localhost:4200', mock: true }),
    /live service port/,
  );
});
