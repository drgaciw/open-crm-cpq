import assert from 'node:assert/strict';
import { test } from 'node:test';
import { assertRequest, mockNetwork } from './simulator-bulk-uat.mjs';

const single = '/api/v1/pricing/simulate';
const bulk = '/api/v1/pricing/simulate/bulk';
const execute = '/api/v1/pricing/execute';

async function mockApi() {
  const origin = 'http://127.0.0.1:14171';
  const evidence = { requests: [], unexpected: [] };
  let intercept;
  const net = await mockNetwork(
    {
      on() {},
      route(_pattern, handler) {
        intercept = handler;
      },
    },
    origin,
    evidence,
  );
  function post(path, body) {
    return intercept({
      request: () => ({
        method: () => 'POST',
        url: () => origin + path,
        postDataJSON: () => body,
      }),
      fulfill: (response) => response,
    });
  }
  return { net, post, evidence };
}

test('Single then Bulk requires the exact routes, bodies and context order', async () => {
  const { net, post, evidence } = await mockApi();
  const first = {
    quoteExternalId: 'Q1',
    lineItems: [{ lineItemType: 'SAAS_SEAT_NAMED' }],
  };
  const second = { quoteExternalId: 'Q2' };
  const input = { contexts: [first, second] };
  net.reply(single, { data: { success: true } });
  net.reply(bulk, { data: { totalRequests: 2 } });

  assert.equal((await post(single, first)).json.data.success, true);
  assert.equal((await post(bulk, input)).json.data.totalRequests, 2);
  await assertRequest(net, 0, single, first);
  await assertRequest(net, 1, bulk, input);
  assert.equal(net.pricing().length, 2);
  assert.deepEqual(evidence.unexpected, []);
  await assert.rejects(
    assertRequest(net, 0, bulk, first),
    assert.AssertionError,
  );
  await assert.rejects(
    assertRequest(net, 1, bulk, { contexts: [second, first] }),
    assert.AssertionError,
  );
});

test('the bulk suite rejects audited execute, query variants and duplicate POSTs', async () => {
  const { net, post, evidence } = await mockApi();
  net.reply(execute, { data: {} });
  net.reply(single, { data: {} });
  assert.equal((await post(execute, {})).status, 501);
  assert.equal((await post(single + '?other=1', {})).status, 501);
  assert.equal((await post(single, {})).status, 200);
  assert.equal((await post(single, {})).status, 501);
  assert.deepEqual(evidence.unexpected, [
    'POST ' + execute,
    'POST ' + single + '?other=1',
    'POST ' + single,
  ]);
});
