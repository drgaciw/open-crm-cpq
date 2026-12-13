/** Authenticated follow-up. Every request goes through the Angular proxy and the JWT gateway. */
import assert from 'node:assert/strict';
import { mkdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { BASE, goto, launch } from './lib/browser.mjs';
import { createApi, unwrap } from './lib/api.mjs';
import { createReport } from './lib/report.mjs';
import { newRunId, ensure } from './uat/fixtures.mjs';
import { mandatoryCompletion, requestEvidence } from './uat/mandatory.mjs';
import { verifyApi } from './uat/contract-api.mjs';
import { openDetail } from './uat/workflows/quote-lifecycle.mjs';

assert.equal(process.env.UAT_ISOLATED, '1');
assert.equal(BASE, 'http://127.0.0.1:14231');
const dir = resolve(process.env.UAT_ARTIFACT_DIR, 'auth');
mkdirSync(dir, { recursive: true });
const report = createReport('results', { strict: true, dir });
const runId = newRunId();
let browser;
const fixtureOperations = new WeakMap();

async function signIn(page, role) {
  await page.goto(BASE + '/oauth2/authorization/entra');
  await completeLogin(page, role);
  return createApi(page.request, { verify: verifyApi(fixtureOperations.get(page)) });
}

async function completeLogin(page, role) {
  await page.getByRole('link', { name: role, exact: true }).waitFor();
  assert.equal(new URL(page.url()).origin, 'https://127.0.0.1:28099');
  await page.getByRole('link', { name: role, exact: true }).click();
  await page.waitForURL(BASE + '/quotes');
  const cookie = (await page.context().cookies(BASE)).find((c) => c.name === 'OPENCRM_SESSION');
  assert.ok(cookie?.httpOnly);
  const response = await page.request.get(BASE + '/api/v1/quotes');
  assert.equal(response.status(), 200);
}

async function approval({ page, secondary }) {
  const adminPage = await secondary();
  const admin = await signIn(adminPage, 'admin');
  const product = await ensure({ api: admin, runId }, 'product');
  const customer = await ensure({ api: admin, runId }, 'pricingCustomer', { externalId: 'UAT-AUTH' });
  const book = await ensure({ api: admin, runId }, 'priceBook', { region: runId });
  await admin.post('/api/v1/price-books/' + book.id + '/entries', {
    productExternalId: String(product.id),
    listPrice: 25,
    currency: 'USD',
  });

  const sellerPage = await secondary();
  const seller = await signIn(sellerPage, 'seller');
  const quote = await ensure({ api: seller, runId }, 'quote', {
    customerExternalId: customer.externalId,
    region: runId,
  });
  const path = '/api/v1/quotes/' + quote.id;
  await seller.post(path + '/line-items', {
    productExternalId: String(product.id),
    productName: product.name,
    listPrice: 25,
    quantity: 2,
  });
  const priced = await seller.post(path + '/calculate');
  assert.equal(priced.totalAmount, 50);
  await openDetail(sellerPage, quote.id);
  const [submitted] = await Promise.all([
    sellerPage.waitForResponse(
      (r) => new URL(r.url()).pathname === path + '/approvals' && r.request().method() === 'POST',
    ),
    sellerPage.getByRole('button', { name: 'Submit', exact: true }).click(),
  ]);
  assert.equal(submitted.status(), 201);
  const body = { expectedVersion: priced.version };
  assert.deepEqual(submitted.request().postDataJSON(), body);
  const receipt = unwrap(await submitted.json());
  assert.equal(receipt.status, 'PENDING');
  assert.equal(receipt.tier, priced.approvalTier ?? 'CFO');
  assert.equal((await seller.post(path + '/approvals', body)).id, receipt.id);
  const decisionPath = '/api/v1/quotes/approvals/' + receipt.id + '/approve';
  await assert.rejects(seller.post(decisionPath, {}), (error) => error.status === 403);
  assert.equal((await seller.get(path)).status, 'PENDING_APPROVAL');

  const reviewer = await signIn(page, 'reviewer');
  await goto(page, '/approvals');
  await page
    .getByRole('button', { name: 'Approve approval #' + receipt.id + ' for quote ' + quote.id, exact: true })
    .click();
  const [response] = await Promise.all([
    page.waitForResponse((r) => new URL(r.url()).pathname === decisionPath && r.request().method() === 'POST'),
    page.getByRole('dialog').getByRole('button', { name: 'Approve', exact: true }).click(),
  ]);
  assert.equal(response.status(), 200);
  const decision = unwrap(await response.json());
  assert.equal(decision.status, 'APPROVED');
  assert.ok(decision.approver && receipt.requestedBy && decision.approver !== receipt.requestedBy);
  const history = await reviewer.get(path + '/approvals/history');
  assert.ok(
    history.some(
      (item) => item.kind === 'GRANTED' && item.approvalId === receipt.id && item.actorId === decision.approver,
    ),
  );
  assert.equal((await seller.get(path)).status, 'APPROVED');
  await openDetail(page, quote.id);
  await page.locator('.quote-highlights').getByText('Approved', { exact: true }).waitFor();
}

async function assets({ page, secondary }) {
  const seller = await signIn(await secondary(), 'seller');
  await assert.rejects(seller.get('/api/v1/assets'), (e) => e.status === 403);
  const reviewer = await signIn(page, 'reviewer');
  await goto(page, '/contracts');
  await page.getByText('UAT-AUTH-1', { exact: true }).first().waitFor();
  const subscriptions = await reviewer.get('/api/v1/subscriptions?page=0&size=10');
  assert.deepEqual(
    subscriptions.content.map((row) => row.subscriptionNumber),
    ['UAT-AUTH-1'],
  );
  await assert.rejects(reviewer.get('/api/v1/subscriptions/90002'), (e) => e.status === 404);
  await assert.rejects(reviewer.get('/api/v1/assets/90002'), (e) => e.status === 404);
  const path = '/api/v1/subscriptions/' + subscriptions.content[0].id;
  const before = await reviewer.get(path);
  await assert.rejects(seller.post(path + '/suspend'), (e) => e.status === 403);
  await assert.rejects(
    reviewer.post(path + '/renew?newEndDate=2030-01-01'),
    (e) => e.status === 410 && JSON.parse(e.body).errorCode === 'SUBSCRIPTION_RENEW_DEPRECATED',
  );
  assert.deepEqual(await reviewer.get(path), before);
  await goto(page, '/assets');
  await page.getByText('SKU-UAT-AUTH-1', { exact: true }).first().waitFor();
  assert.equal(await page.getByText('SKU-UAT-AUTH-2', { exact: true }).count(), 0);
  const rows = await reviewer.get('/api/v1/assets?accountId=UAT-AUTH');
  assert.deepEqual(
    rows.map((row) => row.productRef),
    ['SKU-UAT-AUTH-1'],
  );
  assert.equal(rows[0].subscriptionId, before.id);
  assert.equal((await reviewer.get('/api/v1/assets/' + rows[0].id)).uuid, rows[0].uuid);
}

async function expired({ page }) {
  await signIn(page, 'seller');
  // Allow the local gateway's short session to expire without touching its opaque cookie.
  await page.goto('about:blank');
  await page.waitForTimeout(19000);
  const [response] = await Promise.all([
    page.waitForResponse((r) => new URL(r.url()).pathname === '/api/v1/quotes'),
    page.goto(BASE + '/quotes', { waitUntil: 'commit' }),
  ]);
  assert.equal(response.status(), 401);
  assert.equal(response.headers()['x-opencrm-login'], '/oauth2/authorization/entra');
  await completeLogin(page, 'seller');
  await page.getByRole('heading', { name: 'Quotes', exact: true }).waitFor({ state: 'visible' });
}

const scenarios = { 'UAT-04': approval, 'UAT-10': assets, 'UAT-14': expired };
async function check(id, run) {
  const trace = [];
  const pages = [];
  const fixtures = new Set();
  const start = Date.now();
  async function secondary() {
    const page = await browser.newPage({
      locale: 'en-US',
      timezoneId: 'UTC',
      viewport: { width: 1440, height: 960 },
    });
    pages.push(page);
    fixtureOperations.set(page, fixtures);
    page.setDefaultTimeout(10000);
    page.on('response', (r) => {
      const evidence = requestEvidence(r.request().method(), r.url(), r.status());
      if (evidence) trace.push({ ms: Date.now() - start, ...evidence });
    });
    return page;
  }
  const page = await secondary();
  const screenshot = id + '.png';
  try {
    await run({ page, secondary });
    await page.screenshot({ path: resolve(dir, screenshot), animations: 'disabled', timeout: 30000 });
    report.pass(id, 'Authenticated gateway and isolated test issuer', {
      evidence: { screenshot, requests: trace, fixtures: [...fixtures].sort() },
    });
  } catch (error) {
    const frames = String(error.stack).match(/[^/\s]+\.mjs:\d+:\d+/g);
    writeFileSync(resolve(dir, id + '.trace.json'), JSON.stringify({ trace, frames }, null, 2));
    await page.screenshot({ path: resolve(dir, screenshot) }).catch(() => {});
    report.fail(id, error.status ? 'HTTP ' + error.status : error.name + ' at ' + frames?.[0], {
      evidence: { screenshot, requests: trace },
    });
  } finally {
    await Promise.all(pages.map((p) => p.context().close()));
  }
}

try {
  ({ browser } = await launch({ extraArgs: ['--ignore-certificate-errors-spki-list=' + process.env.TEST_PIN] }));
  await Promise.all(Object.entries(scenarios).map(([id, run]) => check(id, run)));
} catch (error) {
  report.fail('auth-runner', error.name);
} finally {
  await browser?.close();
}
const completion = mandatoryCompletion(report.entries, Object.keys(scenarios));
const failures = report.finish({ runId, completion });
process.exitCode = failures || completion.incomplete.length ? 1 : 0;
