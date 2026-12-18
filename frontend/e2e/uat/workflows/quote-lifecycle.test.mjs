import test from 'node:test';
import assert from 'node:assert/strict';
import { draftWithLine } from './quote-lifecycle.mjs';

test('configuration outage requires the retryable 502, not an unrelated refusal', async () => {
  const { verifyOutageResponse } = await import('./quote-lifecycle.mjs');
  const message = 'The configuration check is unavailable right now. Try submitting again in a few minutes.';
  const banner = message + ' [CONFIGURATION_VALIDATE_UNAVAILABLE]';
  verifyOutageResponse(502, banner, message);
  assert.throws(() => verifyOutageResponse(409, 'Quote pricing is stale [STALE_PRICE]', 'Recalculate'));
  assert.throws(() => verifyOutageResponse(409, banner, message));
  assert.throws(() => verifyOutageResponse(502, 'Unavailable', message));
  assert.throws(() => verifyOutageResponse(502, banner, 'Connection refused'));
  assert.throws(() => verifyOutageResponse(502, banner, 'Submit failed'));
});

test('the USD 25 fixture rejects a positive but wrong total, line amount, quantity or currency', async () => {
  const { verifyFixedPrice } = await import('./quote-lifecycle.mjs');
  const line = { quantity: 3, unitPrice: 25, extendedAmount: 75 };
  const quote = { currency: 'USD', totalAmount: 75, lineItems: [line] };
  verifyFixedPrice(quote, 3);
  assert.throws(() => verifyFixedPrice(quote, 2));
  for (const changed of [{ currency: 'EUR' }, { totalAmount: 74.99 }, { lineItems: [] },
    { lineItems: [{ ...line, unitPrice: 25.01 }] }, { lineItems: [{ ...line, extendedAmount: 50 }] }]) {
    assert.throws(() => verifyFixedPrice({ ...quote, ...changed }, 3));
  }
});

test('quote pricing fixtures use isolated customer and regional price book and track entry cleanup', async () => {
  const calls = [];
  const ledger = [];
  let id = 0;
  const api = {
    async post(path, body) { calls.push({ path, body }); return { id: ++id, ...body }; },
    async get() { throw new Error('fixtures must not search or mutate shared price books'); },
    track(type, id, path) { ledger.push({ type, id, path }); },
  };
  const ctx = { api, runId: 'ISOLATED1' };
  const { quote } = await draftWithLine(ctx);
  const customer = calls.find((x) => x.path === '/api/v1/pricing-customers');
  const book = calls.find((x) => x.path === '/api/v1/price-books');
  const entry = calls.find((x) => /price-books\/\d+\/entries$/.test(x.path));
  assert.equal(book.body.isDefault, false);
  assert.equal(quote.region, book.body.region);
  assert.equal(quote.customerExternalId, customer.body.externalId);
  assert.notEqual(customer.body.externalId, 'CUST-GOLD-001');
  assert.ok(entry);
  assert.ok(ledger.some((x) => x.path === `${entry.path}/${calls.indexOf(entry) + 1}`));
});

test('catalog and price setup use Admin while the seller creates the quote and its lines', async () => {
  const writes = [];
  let id = 0;
  const client = actor => ({
    async post(path, body) {
      writes.push([actor, path]);
      return { id: ++id, ...body };
    },
    track() {},
  });
  const { quote } = await draftWithLine({
    runId: 'ROLEFIXTURE', api: client('seller'), catalogApi: client('catalog'),
  });
  assert.deepEqual(writes, [
    ['catalog', '/api/v1/products'],
    ['catalog', '/api/v1/price-books'],
    ['catalog', '/api/v1/price-books/2/entries'],
    ['catalog', '/api/v1/pricing-customers'],
    ['seller', '/api/v1/quotes'],
    ['seller', `/api/v1/quotes/${quote.id}/line-items`],
  ]);
});

test('quote fixture preserves explicitly requested region', async () => {
  let id = 0;
  const api = { post: async (_path, body) => ({ id: ++id, ...body }), track() {} };
  const { quote } = await draftWithLine({ api, runId: 'ISOLATED2' }, { region: 'EMEA' });
  assert.equal(quote.region, 'EMEA');
});
