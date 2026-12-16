import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  fixtureResult,
  mockApi,
  runSimulatorSingleUat,
} from './simulator-single-uat.mjs';

test('runSimulatorSingleUat rejects missing, shared or non-isolated origins before browser launch', async () => {
  for (const baseUrl of [
    undefined,
    'http://localhost:14171',
    'http://127.0.0.1',
    'http://127.0.0.1:4200',
    'http://127.0.0.1:8080',
    'http://127.0.0.1:8081',
    'http://127.0.0.1:14171/api',
    'http://127.0.0.1:14171?query',
    'http://synthetic:synthetic@127.0.0.1:14171',
    'http://example.invalid:14171',
  ]) {
    await assert.rejects(
      runSimulatorSingleUat({ baseUrl }),
      /explicit origin of an owned, isolated/,
    );
  }
});

test('runSimulatorSingleUat rejects unknown engine or case selections before browser launch', async () => {
  const baseUrl = 'http://127.0.0.1:14171';
  await assert.rejects(
    runSimulatorSingleUat({ baseUrl, engine: 'unknown' }),
    /Unknown Playwright engine/,
  );
  await assert.rejects(
    runSimulatorSingleUat({ baseUrl, caseIds: ['missing'] }),
    /Unknown or empty case selection/,
  );
});

const origin = 'http://127.0.0.1:14171';
const simulate = '/api/v1/pricing/simulate';
const execute = '/api/v1/pricing/execute';

async function mockSingle(audited) {
  const body = {
    currency: 'USD',
    lineItems: [
      {
        productExternalId: 'SYN-1',
        lineItemType: 'SAAS_SEAT_NAMED',
        quantity: 3,
      },
    ],
  };
  const reply = fixtureResult(body, { audited });
  const queue = [reply];
  const evidence = { posts: [], violations: [] };
  let intercept;
  await mockApi(
    {
      route: (_, handler) => {
        intercept = handler;
      },
      routeWebSocket: () => {},
    },
    origin,
    evidence,
    queue,
  );
  function post(path) {
    return intercept({
      request: () => ({
        url: () => origin + path,
        method: () => 'POST',
        postDataJSON: () => body,
        headers: () => ({ 'x-xsrf-token': 'single-uat-csrf' }),
      }),
      fulfill: ({ json }) => json,
      abort: () => 'aborted',
    });
  }
  return { post, reply, queue, evidence, body };
}

for (const [audited, path, banner, wrong] of [
  [false, simulate, 'Simulation OK — not audited', execute],
  [true, execute, 'Audited execute OK', simulate],
]) {
  test(`Single ${banner} permits exactly one ${path} POST`, async () => {
    const { post, reply, queue, evidence, body } = await mockSingle(audited);
    assert.equal(reply.display.status, `${banner} — approval APPROVED · 7 ms`);
    assert.deepEqual(await post(path), reply.json);
    assert.deepEqual(
      evidence.posts.map((p) => [p.method, p.endpoint, p.input]),
      [['POST', path, body]],
    );
    assert.deepEqual(evidence.violations, []);
    assert.equal(queue.length, 0);
    assert.equal(await post(path), 'aborted');
    assert.equal(evidence.violations.length, 1);
  });

  test(`Single ${banner} rejects other paths without consuming the reply`, async () => {
    const { post, queue, evidence } = await mockSingle(audited);
    for (const target of [wrong, simulate + '/bulk', path + '?extra=1']) {
      assert.equal(await post(target), 'aborted');
    }
    assert.equal(evidence.violations.length, 3);
    assert.equal(queue.length, 1);
  });
}
