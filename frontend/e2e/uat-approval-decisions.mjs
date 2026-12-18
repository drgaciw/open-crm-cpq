/** Signed, disposable-stack checks for APPROVAL-01 and APPROVAL-02. See uat/pending-delete.md. */
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { BASE, goto, launch } from './lib/browser.mjs';
import { ApiCallError, createApi } from './lib/api.mjs';
import { approvalSubmitBody } from './lib/approval-submit.mjs';
import { requireDistinctGatewaySessions } from './lib/pending-delete-session.mjs';
import { newRunId } from './uat/fixtures.mjs';
import { draftWithLine, openDetail } from './uat/workflows/quote-lifecycle.mjs';

const runId = newRunId();
const quotes = '/api/v1/quotes/';
const decisions = quotes + 'approvals/';
const roles = ['SELLER', 'CATALOG', 'RESTRICTED', 'APPROVER', 'SECOND_APPROVER'];
let browser;
let step = 'prerequisites';
const ledger = [];

try {
  const base = new URL(BASE);
  if (process.env.UAT_ISOLATED_FIXTURES !== '1' || !['localhost', '127.0.0.1', '[::1]'].includes(base.hostname)
      || base.username || base.password || !['http:', 'https:'].includes(base.protocol)) {
    throw new Error('Isolated loopback stack required');
  }
  const account = process.env.UAT_APPROVAL_ACCOUNT;
  assert.match(account ?? '', /^UAT-[a-z0-9-]+$/i);
  const states = [];
  for (const role of roles) {
    const state = JSON.parse(readFileSync(process.env[`UAT_${role}_STORAGE_STATE`], 'utf8'));
    for (const other of states) {
      requireDistinctGatewaySessions(state, other, { base: BASE, cookieName: process.env.UAT_SESSION_COOKIE_NAME });
    }
    states.push(state);
  }
  const actors = roles.map(role => process.env[`UAT_${role}_ACTOR`]?.trim());
  assert.ok(actors.every(Boolean) && new Set(actors).size === roles.length);
  const session = await launch({ contextOptions: { storageState: states[0] } });
  browser = session.browser;
  const pages = [session.page];
  for (const storageState of states.slice(1)) {
    const context = await browser.newContext({ storageState });
    pages.push(await context.newPage());
  }
  const clients = pages.map(page => createApi(page.request));
  const [seller, catalog, restricted, approver, second] = clients;
  const [sellerPage, , , approverPage] = pages;
  const ctx = { runId, api: seller, catalogApi: catalog };
  const pending = async id => (await approver.get(decisions + 'pending')).find(row => row.id === id);
  const history = id => approver.get(quotes + id + '/approvals/history');
  const quoteStatus = async id => (await seller.get(quotes + id)).status;
  const submit = async () => {
    const { quote } = await draftWithLine(ctx, { customerExternalId: account });
    const path = quotes + quote.id;
    assert.ok(quote.name.startsWith(`UAT-${runId}-`));
    await seller.post(path + '/calculate');
    const body = await approvalSubmitBody(seller.get, quote.id, 'DEAL_DESK');
    const request = await seller.post(path + '/approvals', body);
    ledger.push({ quote: quote.id, approval: request.id });
    assert.equal(request.requestedBy, actors[0]);
    assert.equal(String(request.quoteId), String(quote.id));
    assert.equal(request.status, 'PENDING');
    assert.equal(request.tier, 'CFO');
    assert.equal((await pending(request.id))?.tier, request.tier);
    assert.equal(await quoteStatus(quote.id), 'PENDING_APPROVAL');
    assert.equal((await history(quote.id)).length, 0);
    return { id: request.id, quote: quote.id, path: decisions + request.id };
  };
  const rowButton = (name, req) => approverPage.getByRole('button', {
    name: `${name} approval #${req.id} for quote ${req.quote}`, exact: true,
  });
  const dialog = approverPage.getByRole('dialog');
  const confirm = async (name, req) => {
    const path = req.path + '/' + name.toLowerCase();
    const [response] = await Promise.all([
      approverPage.waitForResponse(r => r.url() === BASE + path && r.request().method() === 'POST'),
      dialog.getByRole('button', { name, exact: true }).click(),
    ]);
    assert.equal(response.status(), 200);
    await dialog.waitFor({ state: 'hidden' });
  };
  const verify = async (req, approved, actor) => {
    assert.equal(await quoteStatus(req.quote), approved ? 'APPROVED' : 'DRAFT');
    assert.equal(await pending(req.id), undefined);
    const events = await history(req.quote);
    assert.equal(events.length, 1);
    assert.equal(events[0].approvalId, req.id);
    assert.equal(events[0].kind, approved ? 'GRANTED' : 'REJECTED');
    assert.equal(events[0].actorId, actor);
  };

  step = 'APPROVAL-01';
  const first = await submit();
  await assert.rejects(restricted.post(first.path + '/approve', {}), e =>
    e instanceof ApiCallError && e.status === 403 && JSON.parse(e.body).errorCode === 'APPROVER_ROLE_REQUIRED');
  assert.equal(await quoteStatus(first.quote), 'PENDING_APPROVAL');
  assert.equal((await pending(first.id))?.status, 'PENDING');
  assert.equal((await history(first.quote)).length, 0);
  await goto(approverPage, '/approvals');
  await rowButton('Approve', first).click();
  await confirm('Approve', first);
  await verify(first, true, actors[3]);
  const before = await history(first.quote);
  await assert.rejects(approver.post(first.path + '/approve', {}), e =>
    e instanceof ApiCallError && e.status === 409 && JSON.parse(e.body).errorCode === 'QUOTE_NOT_PENDING_APPROVAL');
  await verify(first, true, actors[3]);
  assert.deepEqual(await history(first.quote), before);
  console.log('PASS APPROVAL-01 restricted decision refused, CFO approved, replay preserved one decision');

  step = 'APPROVAL-02 rejection';
  const next = await submit();
  await goto(approverPage, '/approvals');
  await rowButton('Reject', next).click();
  await dialog.getByRole('button', { name: 'Cancel', exact: true }).click();
  await dialog.waitFor({ state: 'hidden' });
  assert.equal(await quoteStatus(next.quote), 'PENDING_APPROVAL');
  assert.equal((await pending(next.id))?.status, 'PENDING');
  await rowButton('Reject', next).click();
  await dialog.getByRole('textbox', { name: 'Reason (optional)' }).fill('UAT pricing clarification');
  await confirm('Reject', next);
  await verify(next, false, actors[3]);
  await openDetail(sellerPage, next.quote);
  assert.ok(await sellerPage.getByRole('button', { name: 'Edit', exact: true }).first().isEnabled());

  step = 'APPROVAL-02 concurrent decisions';
  const race = await submit();
  const results = await Promise.allSettled([
    approver.post(race.path + '/approve', {}),
    second.post(race.path + '/reject', { comments: 'UAT competing decision' }),
  ]);
  assert.equal(results.filter(result => result.status === 'fulfilled').length, 1);
  const loser = results.find(result => result.status === 'rejected').reason;
  assert.ok(loser instanceof ApiCallError && loser.status === 409);
  const approved = results[0].status === 'fulfilled';
  await verify(race, approved, approved ? actors[3] : actors[4]);
  console.log('PASS APPROVAL-02 cancel preserved pending, rejection restored editing, one concurrent decision', approved ? 'APPROVED' : 'REJECTED');
} catch (error) {
  // Assertions may contain identifiers or HTTP bodies. Keep the output safe for the evidence ledger.
  console.error(step === 'prerequisites' ? 'BLOCKED' : 'FAIL', step, error.name, error.status ?? '',
    error.stack?.match(/uat-approval-decisions\.mjs:\d+/)?.[0] ?? '');
  process.exitCode = 1;
} finally {
  console.log('Disposable stack', runId, JSON.stringify(ledger));
  await browser?.close();
}
