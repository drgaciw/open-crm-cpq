import { test } from 'node:test';
import assert from 'node:assert/strict';
import { verifySortHeaders, ensureDetailSubject } from './quotes.mjs';

function makeSortPage({
  initialRows,
  pagesBySort,
  sendServerRequests = true,
}) {
  let rows = [...initialRows];
  let searchText = '';
  let ariaSort = null;
  const listeners = new Set();
  const responseWaiters = [];
  let clickCount = 0;

  const visibleRows = () => {
    const q = searchText.trim().toLowerCase();
    return q ? rows.filter((r) => r.toLowerCase().includes(q)) : rows;
  };

  const tableAttached = () => visibleRows().length > 0;

  return {
    on(event, fn) {
      if (event === 'request') listeners.add(fn);
    },
    off(event, fn) {
      if (event === 'request') listeners.delete(fn);
    },
    async waitForTimeout() {},
    waitForResponse(predicate, { timeout = 3000 } = {}) {
      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error('timeout')), Math.min(timeout, 30));
        responseWaiters.push({ predicate, resolve: (r) => { clearTimeout(timer); resolve(r); } });
      });
    },
    getByRole(role, opts = {}) {
      if (role === 'textbox') {
        return {
          async fill(val) { searchText = val; },
        };
      }
      if (role === 'columnheader' && opts.name === 'Name') {
        return {
          async click() {
            if (!tableAttached()) throw new Error('columnheader detached');
            clickCount += 1;
            const dir = clickCount === 1 ? 'asc' : 'desc';
            ariaSort = dir === 'asc' ? 'ascending' : 'descending';
            if (sendServerRequests) {
              const url = `http://localhost:4200/api/v1/quotes?page=0&size=10&sort=name,${dir}`;
              const req = { url: () => url, method: () => 'GET' };
              for (const fn of listeners) fn(req);
              rows = [...(pagesBySort[dir] ?? rows)];
              const resp = { url: () => url, ok: () => true, request: () => req };
              for (const w of [...responseWaiters]) {
                if (w.predicate(resp)) w.resolve(resp);
              }
            }
          },
          async getAttribute(attr) {
            if (!tableAttached()) throw new Error('locator.getAttribute: Timeout 30000ms exceeded (table detached)');
            return attr === 'aria-sort' ? ariaSort : null;
          },
        };
      }
      throw new Error(`unexpected role ${role}`);
    },
    locator(selector) {
      if (selector === 'tr.table-row td:nth-child(2)') {
        return {
          async allInnerTexts() { return visibleRows(); },
        };
      }
      throw new Error(`unexpected locator ${selector}`);
    },
    getSearchText: () => searchText,
  };
}

test('verifySortHeaders succeeds on a seeded DB without filtering out DEMO-* rows', async () => {
  const page = makeSortPage({
    initialRows: ['UAT-RUN1-quote-2', 'UAT-RUN1-quote-1', 'DEMO-060', 'DEMO-059'],
    pagesBySort: {
      asc: ['DEMO-001', 'DEMO-002', 'DEMO-003', 'DEMO-004'],
      desc: ['UAT-RUN1-quote-2', 'UAT-RUN1-quote-1', 'DEMO-060', 'DEMO-059'],
    },
  });

  const detail = await verifySortHeaders(page);
  assert.equal(page.getSearchText(), '');
  assert.match(detail, /rows reordered/);
  assert.match(detail, /ascending/);
  assert.match(detail, /descending/);
});

test('verifySortHeaders still flags H-CPQ-Q-003 defect when clicks neither sort nor request server sort', async () => {
  const page = makeSortPage({
    initialRows: ['UAT-RUN1-quote-2', 'UAT-RUN1-quote-1'],
    pagesBySort: {},
    sendServerRequests: false,
  });

  await assert.rejects(
    () => verifySortHeaders(page),
    (err) => err?.name === 'Defect' && /sent no sort request|left 2 rows in the same order/i.test(err.message),
  );
});

test('ensureDetailSubject creates an isolated pricingCustomer and tracks cleanup instead of using CUST-GOLD-001', async () => {
  const posts = [];
  const tracked = [];
  let seq = 0;
  const ctx = {
    runId: 'QTEST1',
    preflight: { pricingExecute: { state: 'up' } },
    api: {
      async post(path, body) {
        const created = { id: ++seq, ...body };
        posts.push({ path, body });
        return created;
      },
      track(type, id, path) {
        tracked.push({ type, id, path });
      },
    },
  };

  const subject = await ensureDetailSubject(ctx);
  const customerPost = posts.find((p) => p.path === '/api/v1/pricing-customers');
  const quotePost = posts.find((p) => p.path === '/api/v1/quotes');

  assert.ok(customerPost, 'expected pricingCustomer fixture to be created');
  assert.notEqual(customerPost.body.externalId, 'CUST-GOLD-001');
  assert.equal(quotePost.body.customerExternalId, customerPost.body.externalId);
  assert.equal(subject.customerExternalId, customerPost.body.externalId);
  assert.equal(subject.region, 'NA');
  assert.equal(subject.description, 'Detail fixture');
  assert.ok(tracked.some((t) => t.type === 'pricingCustomer' && t.path === `/api/v1/pricing-customers/${customerPost ? 1 : 0}`));
  assert.ok(tracked.some((t) => t.type === 'quote' && t.id === subject.id));
});

test('ensureDetailSubject falls back gracefully when pricingExecute is down', async () => {
  const posts = [];
  let seq = 0;
  const ctx = {
    runId: 'QTEST2',
    preflight: { pricingExecute: { state: 'down' } },
    api: {
      async post(path, body) {
        posts.push({ path, body });
        return { id: ++seq, ...body };
      },
      track() {},
    },
  };

  const subject = await ensureDetailSubject(ctx);
  assert.equal(posts.length, 1);
  assert.equal(posts[0].path, '/api/v1/quotes');
  assert.equal(subject.region, 'NA');
});
