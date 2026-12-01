/** Offline checks for the simulator spec's bulk helpers. Run with: npm run e2e:test */
import test from 'node:test';
import assert from 'node:assert/strict';
import { BULK_CASES, MOCK_FAIL_PREFIX, bulkContext, bulkContexts, mockBulkResponse, runBulkSuite, page } from './simulator.mjs';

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
