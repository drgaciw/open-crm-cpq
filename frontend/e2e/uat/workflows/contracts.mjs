/** Live checks only. No page.route mocks, no shared or pre-existing records. */
import assert from 'node:assert/strict';
import { BASE, goto } from '../../lib/browser.mjs';
import { createApi, unwrap } from '../../lib/api.mjs';
import { blocked, waitUntil } from '../../lib/health.mjs';
import { ensure, uniqueName } from '../fixtures.mjs';
import { draftWithLine, openDetail } from './quote-lifecycle.mjs';
import { bulkContext, BULK } from '../specs/simulator.mjs';

const button = (scope, name) => scope.getByRole('button', { name, exact: true }).first();
const quotePath = (id) => '/api/v1/quotes/' + id;

async function observe(page, method, path, action, status) {
  const [response] = await Promise.all([
    page.waitForResponse((r) => new URL(r.url()).pathname === path && r.request().method() === method),
    action(),
  ]);
  if (status ? response.status() !== status : !response.ok()) {
    const code = (await response.json().catch(() => ({})))?.errorCode;
    throw new Error(
      method + ' ' + path + ' HTTP ' + response.status() + (/^[A-Z_]+$/.test(code ?? '') ? ' ' + code : ''),
    );
  }
  return response;
}

async function leadConversion(ctx) {
  const { api, page } = ctx;
  const account = await ensure(ctx, 'organization');
  const contact = await ensure(ctx, 'contact', { organizationId: account.id });
  const lead = await ensure(ctx, 'lead', {
    organizationId: account.id,
    contactId: contact.id,
    estimatedValue: 4200,
    currency: 'USD',
  });
  const path = '/api/v1/leads/' + lead.id;
  await api.post(path + '/contact');
  const qualified = await api.post(path + '/qualify');
  assert.ok(Date.parse(qualified.qualifiedAt));
  await goto(page, '/leads/' + lead.id);
  page.once('dialog', (dialog) => dialog.accept());
  await observe(page, 'POST', path + '/convert', () => button(page, 'Convert to Deal').click());
  const converted = await api.get(path);
  assert.equal(converted.status, 'CONVERTED');
  const dealPath = '/api/v1/deals/' + converted.convertedDealId;
  api.track('deal', converted.convertedDealId, dealPath);
  const deal = await api.get(dealPath);
  await page.waitForURL(BASE + '/deals/' + deal.id);
  await page.getByRole('heading', { name: lead.title }).first().waitFor();
  assert.deepEqual(
    [deal.organizationId, deal.primaryContactId, deal.sourceLeadId, deal.name, deal.amount, deal.currency],
    [account.id, contact.id, lead.id, lead.title, 4200, 'USD'],
  );
}

async function linkedQuote(ctx) {
  const { page, api, state } = ctx;
  const deal = await ensure(ctx, 'deal');
  const { quote, product } = await draftWithLine(ctx, { dealExternalId: deal.uuid, crmDealType: deal.type });
  await openDetail(page, quote.id);
  await page.getByTestId('quote-lines-table').getByText(product.name, { exact: true }).waitFor();
  const saved = await api.get(quotePath(quote.id));
  assert.equal(saved.dealExternalId, deal.uuid);
  assert.equal(saved.customerExternalId, quote.customerExternalId);
  assert.equal(saved.lineItems[0].productExternalId, String(product.id));
  state.quote = saved;
  state.deal = deal;
}

async function calculate({ page, api, state, reload }) {
  const path = quotePath(state.quote.id);
  await openDetail(page, state.quote.id);
  const response = await observe(page, 'POST', path + '/calculate', () => button(page, 'Calculate').click());
  const priced = unwrap(await response.json());
  await reload();
  await page.locator('.quote-highlights').getByText('$50.00', { exact: true }).first().waitFor();
  const saved = await api.get(path);
  // Independently priced synthetic fixture: USD 25 x 2, 12 months, no discount or tax.
  for (const dto of [priced, saved]) {
    assert.deepEqual(
      [dto.currency, dto.subtotal, dto.totalDiscount, dto.totalTax, dto.totalAmount, dto.arr, dto.tcv],
      ['USD', 50, 0, 0, 50, 600, 600],
    );
    assert.equal(dto.lineItems[0].extendedAmount, 50);
  }
}

async function decide(ctx, action, id) {
  const { page, api } = ctx;
  const path = quotePath(id);
  await openDetail(page, id);
  const before = await api.get(path);
  const submission = await observe(page, 'POST', path + '/approvals', () => button(page, 'Submit').click(), 201);
  const body = { expectedVersion: before.version };
  assert.deepEqual(submission.request().postDataJSON(), body);
  const approval = unwrap(await submission.json());
  assert.equal(approval.status, 'PENDING');
  assert.equal(approval.tier, before.approvalTier ?? 'CFO');
  assert.equal((await api.post(path + '/approvals', body)).id, approval.id);
  assert.equal((await api.get(path)).status, 'PENDING_APPROVAL');
  const decisionPath = '/api/v1/quotes/approvals/' + approval.id + '/' + action.toLowerCase();
  const reviewer = process.env.UAT_APPROVER_STORAGE_STATE;
  const expected = action === 'Approve' ? 'APPROVED' : 'REJECTED';
  // A rejected approval returns the quote itself to DRAFT so the seller can revise it.
  const assertProjection = async () => {
    const stored = await api.get(path);
    assert.equal(stored.status, action === 'Approve' ? 'APPROVED' : 'DRAFT');
    assert.equal(stored.approvalState, expected);
  };
  // The isolated dev stack explicitly supports service-attributed decisions through the BFF.
  // Verify those transitions and the restricted reads separately from human role evidence.
  if (!reviewer && !process.env.UAT_STORAGE_STATE && approval.requestedBy === 'service:approval-routing') {
    await assert.rejects(
      api.get('/api/v1/quotes/approvals/inbox'),
      (error) => error.status === 403 && JSON.parse(error.body).errorCode === 'TENANT_REQUIRED',
    );
    const decision = await api.post(decisionPath, { comments: 'UAT ' + action });
    assert.equal(decision.status, expected);
    assert.equal(decision.approver, 'service:approval-routing');
    await assertProjection();
    const events = await api.get(path + '/approvals');
    assert.deepEqual(
      events.map((item) => [item.id, item.status]),
      [[approval.id, expected]],
    );
    await assert.rejects(api.get(path + '/approvals/history'), (error) => error.status === 404);
    await openDetail(page, id);
    if (action === 'Approve') {
      throw blocked(
        'Dev approval, version replay and restricted reads verified. Seller and reviewer sessions required for role and history checks',
      );
    }
    return;
  }
  if (!reviewer || !process.env.UAT_STORAGE_STATE)
    throw blocked('A separate approver session is required for decision and role checks');
  // Seller and reviewer belong to the same synthetic tenant. The seller may submit but cannot decide.
  await assert.rejects(api.post(decisionPath, {}), (error) => error.status === 403);
  assert.equal((await api.get(path)).status, 'PENDING_APPROVAL');
  await page.context().setStorageState(reviewer);
  await goto(page, '/approvals');
  await button(page, action + ' approval #' + approval.id + ' for quote ' + id).click();
  const dialog = page.getByRole('dialog');
  if (action === 'Reject') await dialog.locator('textarea').fill('UAT revise pricing');
  await observe(page, 'POST', decisionPath, () => button(dialog, action).click());
  const approved = action === 'Approve';
  const history = await createApi(page.request).get(path + '/approvals/history');
  assert.ok(
    history.some(
      (event) =>
        event.approvalId === approval.id && event.actorId && event.kind === (approved ? 'GRANTED' : 'REJECTED'),
    ),
  );
  await assertProjection();
  await page.context().setStorageState(process.env.UAT_STORAGE_STATE);
}

async function editQuote(ctx, id) {
  const { page, api } = ctx;
  const path = quotePath(id);
  const name = uniqueName(ctx.runId, 'édit');
  const notes = 'A & B + 50%';
  await openDetail(page, id);
  const header = page.locator('cpq-quote-header-edit');
  await button(header, 'Edit').click();
  await header.locator('[formControlName="name"]').fill(name);
  await header.locator('[formControlName="notes"]').fill(notes);
  const saved = await observe(page, 'PUT', path, () => button(header, 'Save').click());
  assert.equal(unwrap(await saved.json()).name, name);
  await button(header, 'Edit').waitFor();
  await ctx.reload();
  await button(header, 'Edit').click();
  assert.equal(await header.locator('[formControlName="name"]').inputValue(), name);
  assert.equal(await header.locator('[formControlName="notes"]').inputValue(), notes);
  const persisted = await api.get(path);
  assert.deepEqual([persisted.name, persisted.notes], [name, notes]);
}

async function rejectRevise(ctx) {
  const { quote } = await draftWithLine(ctx);
  await ctx.api.post(quotePath(quote.id) + '/calculate');
  await decide(ctx, 'Reject', quote.id);
  await editQuote(ctx, quote.id);
}

async function accept({ page, api, state }) {
  const { deal, quote } = state;
  const path = '/api/v1/deals/' + deal.id;
  await assert.rejects(
    api.post(path + '/win'),
    (error) => JSON.parse(error.body).errorCode === 'OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE',
  );
  assert.equal((await api.get(path)).stage, deal.stage);
  if ((await api.get(quotePath(quote.id))).status !== 'APPROVED') throw blocked('Requires an approved quote');
  await openDetail(page, quote.id);
  for (const action of ['Send', 'Accept']) {
    await observe(page, 'POST', quotePath(quote.id) + '/' + action.toLowerCase(), () => button(page, action).click());
  }
  assert.equal((await api.get(quotePath(quote.id))).status, 'ACCEPTED');
  await waitUntil(
    () => api.get(path),
    (dto) => dto.stage === 'WON' && dto.acceptedQuoteId === quote.uuid,
    { timeoutMs: 15000, describe: () => 'CRM did not project the accepted quote onto the opportunity' },
  );
}

async function configure(ctx) {
  const { page, api } = ctx;
  const root = await ensure(ctx, 'product', { bundle: true });
  const child = await ensure(ctx, 'product');
  const base = '/api/v1/product-bundles';
  const bundle = await api.post(base, { productId: root.id, name: uniqueName(ctx.runId, 'bundle') });
  const path = base + '/' + bundle.id;
  api.track('bundle', bundle.id, path);
  const item = { productId: child.id, quantity: 1, optional: false, sortOrder: 0 };
  await api.post(path + '/items', item);
  await assert.rejects(
    api.post(path + '/items', { ...item, productId: root.id }),
    (err) => err.status === 400 && JSON.parse(err.body).errorCode === 'BUNDLE_CYCLE',
  );
  assert.deepEqual(
    (await api.get(path)).items.map((i) => i.productId),
    [child.id],
  );
  await goto(page, '/product-bundles/' + bundle.id);
  await page.getByText(bundle.name, { exact: true }).first().waitFor();
  const result = await api.post('/api/v1/configuration/validate', [root.id, child.id]);
  assert.equal(result.valid, true);
  assert.deepEqual(result.violations, []);
}

async function simulate(ctx) {
  const { api, page, state } = ctx;
  const customer = await ensure(ctx, 'pricingCustomer');
  const product = await ensure(ctx, 'product');
  const book = await ensure(ctx, 'priceBook');
  const path = '/api/v1/price-books/' + book.id;
  const sku = String(product.id);
  const entry = await api.post(path + '/entries', {
    productExternalId: sku,
    listPrice: 25,
    currency: 'USD',
    effectiveStartDate: '2025-01-01',
    unitOfMeasure: 'EACH',
  });
  api.track('entry', entry.id, path + '/entries/' + entry.id);
  const lookup = path + '/list-price?sku=' + sku + '&currency=USD';
  const price = await api.get(lookup);
  assert.equal(price.matched, true);
  assert.equal(price.currency, 'USD');
  assert.equal(price.amount, 25);
  await goto(page, '/pricing/simulator');
  for (const [name, value] of Object.entries({
    customerExternalId: customer.externalId,
    productExternalId: sku,
    quantity: '2',
  })) {
    await page.locator('[formControlName="' + name + '"]').fill(value);
  }
  const response = await observe(page, 'POST', BULK.executeEndpoint, () => button(page, 'Simulate').click());
  const result = unwrap(await response.json());
  assert.equal(result.success, true);
  assert.equal(result.lineResults[0].listPrice, price.amount);
  assert.equal(result.waterfall.netPrice, 50);
  await page.locator('.result-panel').getByText('$50.00', { exact: true }).first().waitFor();
  state.context = response.request().postDataJSON();
}

export async function openBulk(page, contexts) {
  await goto(page, '/pricing/simulator');
  await page.getByRole('tab', { name: 'Bulk' }).click();
  await page.getByTestId(BULK.testIds.input).fill(JSON.stringify(contexts));
}

async function bulk({ page, state, runId }) {
  const first = { ...state.context, quoteExternalId: 'Q-1' };
  const third = { ...first, quoteExternalId: 'Q-3', lineItems: [{ ...first.lineItems[0], quantity: 3 }] };
  const contexts = [first, bulkContext(2, { customerExternalId: uniqueName(runId, 'absent') }), third];
  await openBulk(page, contexts);
  const response = await observe(page, 'POST', BULK.endpoint, () => page.getByTestId(BULK.testIds.simulate).click());
  const result = unwrap(await response.json());
  assert.deepEqual(
    result.results.map((row) => row.success),
    [true, false, true],
  );
  assert.deepEqual(
    result.results.map((row) => row.waterfall?.netPrice),
    [50, undefined, 75],
  );
  const rows = page.getByTestId(BULK.testIds.viewport).locator('tr');
  for (const [index, status] of ['Success', 'Failed', 'Success'].entries()) {
    await rows.nth(index).filter({ hasText: contexts[index].quoteExternalId }).filter({ hasText: status }).waitFor();
  }
}

async function contracts({ api, page }) {
  await goto(page, '/contracts');
  await page.getByRole('heading', { name: 'Contracts', exact: true }).first().waitFor();
  const subscriptions = await api.get('/api/v1/subscriptions?page=0&size=1');
  assert.ok(Array.isArray(subscriptions.content));
  // The retired route must short-circuit before lookup, even for an absent record.
  await assert.rejects(
    api.post('/api/v1/subscriptions/0/renew?newEndDate=2030-01-01'),
    (err) => err.status === 410 && JSON.parse(err.body).errorCode === 'SUBSCRIPTION_RENEW_DEPRECATED',
  );
  await goto(page, '/assets');
  await page.getByRole('heading', { name: 'Assets', exact: true }).first().waitFor();
  const assets = await api.get('/api/v1/assets').catch((error) => {
    if (error.status === 403) throw blocked('Asset read requires an authorized principal');
    throw error;
  });
  assert.ok(Array.isArray(assets));
  if (!subscriptions.content.length || !assets.length)
    throw blocked('No authorized subscription and installed asset fixtures');
}

async function conflict(ctx) {
  const { api, page } = ctx;
  const { quote } = await draftWithLine(ctx);
  const path = quotePath(quote.id);
  await api.post(path + '/calculate');
  await openDetail(page, quote.id);
  const concurrent = uniqueName(ctx.runId, 'other');
  await api.put(path, { name: concurrent });
  const response = await observe(page, 'POST', path + '/approvals', () => button(page, 'Submit').click(), 409);
  assert.equal((await response.json()).errorCode, 'STALE_APPROVAL_SUBMISSION');
  await page
    .locator('.error-banner[role="alert"]')
    .filter({ hasText: /changed|stale|conflict/i })
    .first()
    .waitFor();
  const saved = await api.get(path);
  assert.equal(saved.status, 'DRAFT');
  assert.equal(saved.name, concurrent);
  await ctx.reload();
  await page.getByText(concurrent, { exact: true }).first().waitFor();
}

async function document(ctx) {
  const { page, api } = ctx;
  const { quote } = await draftWithLine(ctx);
  const path = quotePath(quote.id) + '/documents';
  await openDetail(page, quote.id);
  await page.getByRole('tab', { name: 'Documents' }).click();
  const response = await observe(page, 'POST', path + '/generate', () => button(page, 'Generate').click(), 201);
  const doc = unwrap(await response.json());
  assert.equal(doc.documentType, 'PROPOSAL');
  assert.equal(doc.quoteId, quote.id);
  assert.equal((await api.get(path))[0].id, doc.id);
  const file = await observe(page, 'GET', path + '/' + doc.id + '/download', () => button(page, 'Download').click());
  const bytes = await file.body();
  assert.equal(bytes.length, doc.fileSize);
  assert.equal(bytes.subarray(0, 5).toString(), '%PDF-');
}

async function expired({ page }) {
  // A permissive dev profile cannot establish session expiry. Keep the intercepted check separate.
  await goto(page, '/organizations');
  await page.context().clearCookies();
  const response = await page.request.get(BASE + '/api/v1/organizations', { maxRedirects: 0 });
  if (response.ok()) throw blocked('Gateway permits anonymous reads. Session expiry requires an authenticated BFF');
  assert.equal(response.status(), 401);
  const login = response.headers()['x-opencrm-login'];
  assert.match(login, /^\/[^/]/);
  assert.equal(new URL(login, BASE).origin, new URL(BASE).origin);
  const [request] = await Promise.all([
    page.waitForRequest(BASE + login),
    page.goto(BASE + '/organizations', { waitUntil: 'commit' }),
  ]);
  assert.ok(request.isNavigationRequest());
}

export const live = [
  ['UAT-01', 'crm', leadConversion],
  ['UAT-02', 'crm product pricebook quote pricing', linkedQuote],
  ['UAT-03', 'UAT-02 pricingExecute', calculate],
  ['UAT-04', 'UAT-03 configValidate approvalsBff', (ctx) => decide(ctx, 'Approve', ctx.state.quote.id)],
  ['UAT-05', 'product pricebook quote pricing pricingExecute configValidate approvalsBff', rejectRevise],
  ['UAT-06', 'UAT-03', accept],
  ['UAT-07', 'product configValidate', configure],
  ['UAT-08', 'product pricing pricingExecute pricebook', simulate],
  ['UAT-09', 'UAT-08', bulk],
  ['UAT-10', '', contracts],
  ['UAT-11', 'quote', async (ctx) => editQuote(ctx, (await ensure(ctx, 'quote')).id)],
  ['UAT-12', 'product pricebook quote pricing pricingExecute', conflict],
  ['UAT-13', 'product pricebook quote pricing', document],
  ['UAT-14', '', expired],
];
