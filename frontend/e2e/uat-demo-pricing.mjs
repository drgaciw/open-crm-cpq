/**
 * Run after seed-demo.mjs --only catalog. Pass the same --dir to this script.
 * A temporary NA/USD book is created only when there is no competing book,
 * then removed with its entry through the API ledger, even on failure.
 */
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { parseArgs } from 'node:util';
import { createApi, unwrap } from './lib/api.mjs';
import { BASE, launch } from './lib/browser.mjs';
import { BULK, bulkContext, page as simulator } from './uat/specs/simulator.mjs';

const booksPath = '/api/v1/price-books';

async function regionFree(api) {
  for (let page = 0; ; page++) {
    const books = await api.get(booksPath + '?size=100&page=' + page);
    if (books.content.some((book) => book.region === 'NA' || book.isDefault)) return false;
    if (books.last || books.content.length === 0) return true;
  }
}

async function exerciseSimulator(page, api, catalog) {
  const { products, customers, region } = catalog;
  const [product] = products;
  const posts = [];
  page.on('request', (request) => {
    const path = new URL(request.url()).pathname;
    if (request.method() === 'POST' && [BULK.endpoint, BULK.executeEndpoint].includes(path)) posts.push(path);
  });

  async function submit(button, endpoint) {
    const [response] = await Promise.all([
      page.waitForResponse((r) => r.request().method() === 'POST' && new URL(r.url()).pathname === endpoint),
      button.click(),
    ]);
    return {
      status: response.status(),
      request: response.request().postDataJSON(),
      body: unwrap(await response.json()),
    };
  }

  await page.goto(BASE + simulator.path);
  await page.getByRole('heading', { name: simulator.heading, exact: true }).waitFor();
  const field = (name) => page.locator('[formControlName="' + name + '"]');
  const single = page.getByRole('button', { name: /Simulate/ });
  await field('customerExternalId').fill(customers[0].externalId);
  await field('productExternalId').fill(product.sku);
  await field('quantity').fill('1.5');
  await field('quantity').blur();
  await page.getByText('Enter a whole quantity.').waitFor();
  assert.ok(await single.isDisabled());
  assert.deepEqual(posts, []);
  console.log('PASS Invalid quantity blocked before pricing execute');
  await field('quantity').fill('2');
  if (await regionFree(api)) {
    const failure = await submit(single, BULK.executeEndpoint);
    assert.equal(failure.status, 400);
    assert.equal(failure.body.errorCode, 'NO_PRICE_BOOK');
    await page.getByText('Simulation failed', { exact: true }).waitFor();
    await page.getByText(/NO_PRICE_BOOK/).waitFor();
    console.log('PASS Missing NA price book surfaced HTTP 400 NO_PRICE_BOOK');
    assert.ok(await regionFree(api), 'NA became occupied during the run');
    const book = await api.post(booksPath, {
      name: 'UAT Temporary ' + randomUUID(),
      region: 'NA',
      currency: 'USD',
      isDefault: false,
    });
    const path = booksPath + '/' + book.id;
    api.track('price-book', book.id, path);
    const entry = await api.post(path + '/entries', {
      productExternalId: product.sku,
      listPrice: product.listPrice,
      currency: 'USD',
    });
    api.track('entry', entry.id, path + '/entries/' + entry.id);
    const success = await submit(single, BULK.executeEndpoint);
    assert.equal(success.status, 200);
    assert.equal(success.request.region, 'NA');
    assert.equal(success.request.lineItems[0].productExternalId, product.sku);
    assert.equal(success.body.success, true);
    assert.ok(success.body.waterfall.netPrice > 0);
    await page.getByText(/Execute OK/).waitFor();
    console.log('PASS Single NA pricing execute with temporary non-default price book');
  } else {
    console.log('SKIP NA already has a regional or default price book; leaving it untouched');
  }

  await page.getByRole('tab', { name: 'Bulk' }).click();
  const ids = BULK.testIds;
  const input = page.getByTestId(ids.input);
  const simulate = page.getByTestId(ids.simulate);
  await input.fill('{broken');
  await simulate.click();
  await page.getByTestId(ids.validation).waitFor();
  assert.ok(!posts.includes(BULK.endpoint));
  console.log('PASS Malformed bulk JSON blocked without an API request');

  const contexts = [0, 1].map((i) =>
    bulkContext(i + 1, {
      customerExternalId: customers[i].externalId,
      region,
      lineItems: [{ productExternalId: products[i].sku, lineItemType: 'SUBSCRIPTION', quantity: i + 1 }],
    }),
  );
  await input.fill(JSON.stringify(contexts));
  const bulk = await submit(simulate, BULK.endpoint);
  assert.equal(bulk.status, 200);
  assert.equal(posts.filter((path) => path === BULK.endpoint).length, 1);
  assert.equal(bulk.body.totalRequests, 2);
  assert.equal(bulk.body.successfulRequests, 2);
  assert.equal(bulk.body.failedRequests, 0);
  assert.equal(bulk.body.results.length, 2);
  assert.ok(bulk.body.results.every((result) => result.success && result.waterfall.netPrice > 0));
  const summary = page.getByTestId(ids.summary);
  await summary.getByText('Successful requests: 2').waitFor();
  await summary.getByText('Failed requests: 0').waitFor();
  for (const { lineItems } of contexts) {
    await page.getByTestId(ids.viewport).getByText(lineItems[0].productExternalId, { exact: true }).waitFor();
  }
  console.log('PASS Bulk priced two seeded customers and SKUs in ' + region + ' in one request');
}

const {
  values: { dir },
} = parseArgs({ options: { dir: { type: 'string', default: '.ci-tmp/demo' } } });
const { catalog } = JSON.parse(await readFile(resolve(dir, 'catalog.json'), 'utf8'));
assert.ok(['http://localhost:4200', 'http://127.0.0.1:4200'].includes(BASE), 'Local stack only');
assert.equal(catalog.region, 'DEMO-NA');
assert.ok(catalog.products.slice(0, 2).every((product) => product.sku.startsWith('DEMO-')));
const { browser, page } = await launch();
const api = createApi(page.request);
try {
  await exerciseSimulator(page, api, catalog);
} finally {
  try {
    const count = api.ledger.length;
    const residue = await api.teardown();
    assert.deepEqual(residue, []);
    if (count) assert.ok(await regionFree(api), 'Expected temporary price book to be removed');
    console.log('PASS Cleanup removed ' + count + ' temporary records');
  } finally {
    await browser.close();
  }
}
