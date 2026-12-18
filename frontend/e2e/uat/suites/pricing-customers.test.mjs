import { test } from 'node:test';
import assert from 'node:assert/strict';
import suite, {
  verifyPricingCustomerPersistence,
  verifySortHeaders,
} from './pricing-customers.mjs';

function makeSortPage({
  initialRows,
  pagesBySort = {},
  sendServerRequests = true,
}) {
  let rows = [...initialRows];
  let ariaSort = null;
  let clickCount = 0;
  const listeners = new Set();
  const responseWaiters = [];

  return {
    on(event, fn) {
      if (event === 'request') listeners.add(fn);
    },
    off(event, fn) {
      if (event === 'request') listeners.delete(fn);
    },
    waitForResponse(predicate, { timeout = 1000 } = {}) {
      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error('timeout')), Math.min(timeout, 25));
        responseWaiters.push({
          predicate,
          resolve: (r) => {
            clearTimeout(timer);
            resolve(r);
          },
        });
      });
    },
    getByRole(role, opts = {}) {
      if (role === 'columnheader' && opts.name === 'Name') {
        return {
          async click() {
            clickCount += 1;
            const dir = clickCount === 1 ? 'asc' : 'desc';
            ariaSort = dir === 'asc' ? 'ascending' : 'descending';
            if (sendServerRequests) {
              const url = `http://localhost:4200/api/v1/pricing-customers?page=0&size=20&sort=name,${dir}`;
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
            return attr === 'aria-sort' ? ariaSort : null;
          },
        };
      }
      throw new Error(`unexpected role ${role}`);
    },
    locator(selector) {
      if (selector === 'tr.table-row td:nth-child(1)') {
        return {
          async allInnerTexts() {
            return rows;
          },
        };
      }
      throw new Error(`unexpected locator ${selector}`);
    },
  };
}

test('pricing-customers suite exports expected id, backend, and run()', () => {
  assert.equal(suite.id, 'pricing-customers');
  assert.equal(suite.backend, 'pricing');
  assert.equal(typeof suite.run, 'function');
});

test('verifyPricingCustomerPersistence passes when all fields match and externalId is unchanged', () => {
  const detail = verifyPricingCustomerPersistence(
    {
      id: 11,
      externalId: 'UAT-RUN1-cust-ext-1',
      name: 'UAT-RUN1-cust-edited',
      type: 'PARTNER',
      industry: 'Finance',
      segment: 'ENTERPRISE',
      region: 'APAC',
      churnScore: 40,
      annualRevenue: 250000,
    },
    {
      externalId: 'UAT-RUN1-cust-ext-1',
      name: 'UAT-RUN1-cust-edited',
      type: 'PARTNER',
      industry: 'Finance',
      segment: 'ENTERPRISE',
      region: 'APAC',
      churnScore: 40,
      annualRevenue: 250000,
    },
  );
  assert.match(detail, /externalId=UAT-RUN1-cust-ext-1/);
  assert.match(detail, /ENTERPRISE/);
});

test('verifyPricingCustomerPersistence throws when externalId changes or fields fail to persist', () => {
  assert.throws(
    () => verifyPricingCustomerPersistence(
      {
        externalId: 'MUTATED-EXT',
        name: 'Old',
        type: 'ACCOUNT',
        industry: 'Tech',
        segment: 'SMB',
        region: 'EMEA',
        churnScore: 25,
        annualRevenue: 125000,
      },
      {
        externalId: 'UAT-RUN1-cust-ext-1',
        name: 'Edited',
        type: 'PARTNER',
        industry: 'Finance',
        segment: 'ENTERPRISE',
        region: 'APAC',
        churnScore: 40,
        annualRevenue: 250000,
      },
    ),
    (err) => /externalId/.test(err.message) && /segment/.test(err.message) && /annualRevenue/.test(err.message),
  );
});

test('verifySortHeaders passes on a seeded DB when server sort reorders rows', async () => {
  const page = makeSortPage({
    initialRows: ['DEMO-Alpha', 'DEMO-Beta', 'UAT-RUN1-cust-1'],
    pagesBySort: {
      asc: ['DEMO-Alpha', 'DEMO-Beta', 'UAT-RUN1-cust-1'],
      desc: ['UAT-RUN1-cust-1', 'DEMO-Beta', 'DEMO-Alpha'],
    },
    sendServerRequests: true,
  });

  const detail = await verifySortHeaders(page, { responseTimeoutMs: 50 });
  assert.match(detail, /rows reordered/);
  assert.match(detail, /ascending/);
  assert.match(detail, /descending/);
});

test('verifySortHeaders throws Defect when clicking Name sets aria-sort without sending sort requests or reordering rows', async () => {
  const page = makeSortPage({
    initialRows: ['DEMO-Alpha', 'DEMO-Beta'],
    sendServerRequests: false,
  });

  await assert.rejects(
    () => verifySortHeaders(page, { responseTimeoutMs: 50 }),
    (err) => err?.name === 'Defect' && /sent no sort request|same order/i.test(err.message),
  );
});
