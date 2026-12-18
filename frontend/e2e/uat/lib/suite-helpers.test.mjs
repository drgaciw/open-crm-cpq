import { describe, test } from 'node:test';
import assert from 'node:assert/strict';
import { ApiCallError } from '../../lib/api.mjs';
import {
  named,
  squash,
  searchBox,
  findRow,
  isGone,
  expectGone,
  openRowMenu,
  assertNoNavigation,
} from './suite-helpers.mjs';

describe('named', () => {
  test('matches exact name and non-digit continuations, but not longer numeric suffixes', () => {
    const re = named('UAT-abc-deal-3');
    assert.ok(re instanceof RegExp);
    assert.equal(re.test('UAT-abc-deal-3'), true);
    assert.equal(re.test('UAT-abc-deal-3 Prospecting'), true);
    assert.equal(re.test('UAT-abc-deal-3-edited'), true);
    assert.equal(re.test('UAT-abc-deal-30'), false);
    assert.equal(re.test('UAT-abc-deal-31 Prospecting'), false);
  });

  test('escapes RegExp metacharacters in names', () => {
    const raw = 'Acme [US] (v1.0) $100+ *test? ^a|b\\c {2}';
    const re = named(raw);
    assert.equal(re.test(raw), true);
    assert.equal(re.test('Acme XUSX (v1X0) $100+ *test? ^a|b\\c {2}'), false);
  });
});

describe('squash', () => {
  test('collapses internal whitespace and trims ends', () => {
    assert.equal(squash('  hello\t\n  world   from\r\nUAT  '), 'hello world from UAT');
  });

  test('returns empty string for null, undefined, and whitespace-only input', () => {
    assert.equal(squash(null), '');
    assert.equal(squash(undefined), '');
    assert.equal(squash('   \n\t  '), '');
  });
});

describe('searchBox', () => {
  test('queries textbox role with exact placeholder name', () => {
    const calls = [];
    const fakeLocator = { kind: 'search-input' };
    const page = {
      getByRole(role, opts) {
        calls.push({ role, opts });
        return fakeLocator;
      },
    };

    const result = searchBox(page, 'Search accounts...');
    assert.equal(result, fakeLocator);
    assert.deepEqual(calls, [{ role: 'textbox', opts: { name: 'Search accounts...', exact: true } }]);
  });
});

function makeFindRowPage({
  responsesToEmit = [],
  rowTexts = [],
  rejectWaitForResponse = false,
} = {}) {
  const events = [];
  const waiters = [];
  const rowFilterCalls = [];
  const waitForCalls = [];
  let waitForResponseOpts = null;

  function makeRowsLocator(source, rows) {
    return {
      source,
      filter({ hasText }) {
        rowFilterCalls.push({ source, hasText });
        const matched = rows.filter((text) => (
          hasText instanceof RegExp ? hasText.test(text) : text.includes(hasText)
        ));
        return {
          first() {
            const firstText = matched[0] ?? null;
            return {
              text: firstText,
              source,
              async waitFor(opts) {
                waitForCalls.push(opts);
                events.push(`row.waitFor:${firstText}`);
                if (firstText === null) throw new Error(`no row matching ${String(hasText)}`);
              },
            };
          },
        };
      },
    };
  }

  const page = {
    getByRole(role, opts) {
      if (role === 'textbox') {
        return {
          async fill(value) {
            events.push(`fill:${opts.name}:${value}`);
            for (const resp of responsesToEmit) {
              for (const waiter of [...waiters]) {
                if (waiter.predicate(resp)) waiter.resolve(resp);
              }
            }
          },
        };
      }
      if (role === 'row') {
        return makeRowsLocator('role:row', rowTexts);
      }
      throw new Error(`unexpected role ${role}`);
    },
    locator(selector) {
      return makeRowsLocator(`locator:${selector}`, rowTexts);
    },
    waitForResponse(predicate, opts) {
      waitForResponseOpts = opts;
      events.push('waitForResponse:registered');
      if (rejectWaitForResponse) {
        return Promise.reject(new Error('Timeout waiting for search response'));
      }
      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error('no matching response emitted')), 50);
        waiters.push({
          predicate,
          resolve: (resp) => {
            clearTimeout(timer);
            events.push(`response:${resp.url()}`);
            resolve(resp);
          },
        });
      });
    },
    _debug: { events, rowFilterCalls, waitForCalls, getWaitForResponseOpts: () => waitForResponseOpts },
  };

  return page;
}

function makeResponse(url, { method = 'GET', ok = true } = {}) {
  return {
    url: () => url,
    ok: () => ok,
    request: () => ({ method: () => method }),
  };
}

describe('findRow', () => {
  test('navigates, waits for matching GET <apiPath>/search ok response while filling searchBox, and returns visible row', async () => {
    const gotoCalls = [];
    const gotoFn = async (_page, path) => {
      gotoCalls.push(path);
    };

    const page = makeFindRowPage({
      responsesToEmit: [
        makeResponse('http://localhost:4200/api/v1/organizations/search?q=UAT-1-org-3', { method: 'POST', ok: true }),
        makeResponse('http://localhost:4200/api/v1/organizations/search?q=UAT-1-org-3', { method: 'GET', ok: false }),
        makeResponse('http://localhost:4200/api/v1/organizations/search?q=stale-query', { method: 'GET', ok: true }),
        makeResponse('http://localhost:4200/api/v1/contacts/search?q=UAT-1-org-3', { method: 'GET', ok: true }),
        makeResponse('http://localhost:4200/api/v1/organizations/search?q=UAT-1-org-3&page=0&size=20', { method: 'GET', ok: true }),
      ],
      rowTexts: ['UAT-1-org-30 Active', 'UAT-1-org-3 Active'],
    });

    const row = await findRow(page, {
      path: '/organizations',
      apiPath: '/api/v1/organizations',
      searchPlaceholder: 'Search accounts...',
      query: 'UAT-1-org-3',
      gotoFn,
    });

    assert.deepEqual(gotoCalls, ['/organizations']);
    assert.equal(page._debug.events[0], 'waitForResponse:registered');
    assert.equal(page._debug.events[1], 'fill:Search accounts...:UAT-1-org-3');
    assert.equal(page._debug.events[2], 'response:http://localhost:4200/api/v1/organizations/search?q=UAT-1-org-3&page=0&size=20');
    assert.equal(row.text, 'UAT-1-org-30 Active');
    assert.deepEqual(page._debug.getWaitForResponseOpts(), { timeout: 10000 });
    assert.deepEqual(page._debug.waitForCalls, [{ state: 'visible', timeout: 10000 }]);
  });

  test('uses boundary-safe named() matcher when exactBoundary is true', async () => {
    const page = makeFindRowPage({
      responsesToEmit: [
        makeResponse('http://localhost:4200/api/v1/deals/search?q=UAT-1-deal-3'),
      ],
      rowTexts: ['UAT-1-deal-30 Prospecting', 'UAT-1-deal-3 Prospecting'],
    });

    const row = await findRow(page, {
      path: '/deals',
      apiPath: '/api/v1/deals',
      searchPlaceholder: 'Search opportunities...',
      query: 'UAT-1-deal-3',
      exactBoundary: true,
      gotoFn: async () => {},
    });

    assert.equal(row.text, 'UAT-1-deal-3 Prospecting');
    assert.ok(page._debug.rowFilterCalls[0].hasText instanceof RegExp);
  });

  test('matches URL-encoded query and supports custom matchText, rowLocator, and timeout', async () => {
    const page = makeFindRowPage({
      responsesToEmit: [
        makeResponse('http://localhost:4200/api/v1/products/search?term=Acme%20Pro%20%2B1&page=0'),
      ],
      rowTexts: ['SKU-99 Acme Pro +1'],
    });

    const row = await findRow(page, {
      path: '/catalog',
      apiPath: '/api/v1/products',
      searchPlaceholder: 'Search products...',
      query: 'Acme Pro +1',
      matchText: /SKU-99/,
      rowLocator: (p) => p.locator('tr.table-row'),
      timeout: 4500,
      gotoFn: async () => {},
    });

    assert.equal(row.source, 'locator:tr.table-row');
    assert.equal(row.text, 'SKU-99 Acme Pro +1');
    assert.deepEqual(page._debug.getWaitForResponseOpts(), { timeout: 4500 });
    assert.deepEqual(page._debug.waitForCalls, [{ state: 'visible', timeout: 4500 }]);
  });

  test('supports client-side search when apiPath is omitted', async () => {
    const page = makeFindRowPage({
      rowTexts: ['UAT-1-quote-1 DRAFT'],
    });

    const row = await findRow(page, {
      path: '/quotes',
      searchPlaceholder: 'Search quotes...',
      query: 'UAT-1-quote-1',
      gotoFn: async () => {},
    });

    assert.equal(row.text, 'UAT-1-quote-1 DRAFT');
    assert.equal(page._debug.getWaitForResponseOpts(), null);
  });

  test('propagates timeout error when search API response does not arrive', async () => {
    const page = makeFindRowPage({
      rejectWaitForResponse: true,
      rowTexts: ['UAT-1-org-1'],
    });

    await assert.rejects(
      () => findRow(page, {
        path: '/organizations',
        apiPath: '/api/v1/organizations',
        searchPlaceholder: 'Search accounts...',
        query: 'UAT-1-org-1',
        gotoFn: async () => {},
      }),
      /Timeout waiting for search response/,
    );
  });
});

describe('isGone & expectGone', () => {
  test('isGone returns true on ApiCallError 404 and false on success', async () => {
    const api404 = {
      async get(path) {
        throw new ApiCallError('GET', `http://localhost:4200${path}`, 404, 'Not Found');
      },
    };
    const apiOk = {
      async get() {
        return { id: 42 };
      },
    };

    assert.equal(await isGone(api404, '/api/v1/contacts/42'), true);
    assert.equal(await isGone(apiOk, '/api/v1/contacts/42'), false);
  });

  test('isGone rethrows non-404 ApiCallError and arbitrary errors', async () => {
    const api500 = {
      async get(path) {
        throw new ApiCallError('GET', `http://localhost:4200${path}`, 500, 'Boom');
      },
    };
    const apiNetwork = {
      async get() {
        throw new TypeError('socket hang up');
      },
    };

    await assert.rejects(() => isGone(api500, '/api/v1/deals/1'), (err) => err instanceof ApiCallError && err.status === 500);
    await assert.rejects(() => isGone(apiNetwork, '/api/v1/deals/1'), TypeError);
  });

  test('expectGone returns proof string on 404 and throws clear Error if still readable', async () => {
    const api404 = {
      async get(path) {
        throw new ApiCallError('GET', `http://localhost:4200${path}`, 404, '');
      },
    };
    const apiStillThere = {
      async get() {
        return { id: 9 };
      },
    };
    const api503 = {
      async get(path) {
        throw new ApiCallError('GET', `http://localhost:4200${path}`, 503, 'Unavailable');
      },
    };

    assert.equal(await expectGone(api404, '/api/v1/products/9'), 'GET /api/v1/products/9 -> 404');
    await assert.rejects(
      () => expectGone(apiStillThere, '/api/v1/products/9'),
      (err) => err instanceof Error && err.message.includes('/api/v1/products/9'),
    );
    await assert.rejects(
      () => expectGone(api503, '/api/v1/products/9'),
      (err) => err instanceof ApiCallError && err.status === 503,
    );
  });
});

describe('openRowMenu', () => {
  test('clicks named trigger when triggerName is passed and normalizes Material icon ligatures', async () => {
    const actions = [];
    const row = {
      getByRole(role, opts) {
        actions.push({ target: 'row.getByRole', role, opts });
        return {
          async click() {
            actions.push({ target: 'trigger.click', named: true });
          },
        };
      },
    };
    const page = {
      getByRole(role) {
        assert.equal(role, 'menuitem');
        return {
          first() {
            return {
              async waitFor(opts) {
                actions.push({ target: 'menuitem.waitFor', opts });
              },
            };
          },
          async allInnerTexts() {
            return [
              'edit Edit',
              '  arrow_forward\n  Advance   Stage  ',
              'delete_outline\tDelete',
              'Mark Won',
            ];
          },
        };
      },
    };

    const labels = await openRowMenu(page, row, 'Actions for Deal 1');
    assert.deepEqual(labels, ['Edit', 'Advance Stage', 'Delete', 'Mark Won']);
    assert.deepEqual(actions[0], {
      target: 'row.getByRole',
      role: 'button',
      opts: { name: 'Actions for Deal 1', exact: true },
    });
    assert.deepEqual(actions[1], { target: 'trigger.click', named: true });
    assert.deepEqual(actions[2], { target: 'menuitem.waitFor', opts: { state: 'visible' } });
  });

  test('falls back to last button in row when triggerName is omitted', async () => {
    const actions = [];
    const row = {
      getByRole(role, opts) {
        actions.push({ role, opts });
        return {
          last() {
            return {
              async click() {
                actions.push({ clickedLast: true });
              },
            };
          },
        };
      },
    };
    const page = {
      getByRole(role) {
        assert.equal(role, 'menuitem');
        return {
          first() {
            return { async waitFor() {} };
          },
          async allInnerTexts() {
            return ['edit Edit', 'delete Delete'];
          },
        };
      },
    };

    const labels = await openRowMenu(page, row);
    assert.deepEqual(labels, ['Edit', 'Delete']);
    assert.deepEqual(actions, [{ role: 'button', opts: undefined }, { clickedLast: true }]);
  });
});

describe('assertNoNavigation', () => {
  test('waits settleMs and succeeds when pathname matches expectedPath', async () => {
    const waited = [];
    const page = {
      async waitForTimeout(ms) {
        waited.push(ms);
      },
      url: () => 'http://localhost:4200/organizations?page=1#top',
    };

    await assertNoNavigation(page, '/organizations');
    assert.deepEqual(waited, [500]);

    await assertNoNavigation(page, '/organizations', { settleMs: 650 });
    assert.deepEqual(waited, [500, 650]);
  });

  test('throws Error when a stray navigation occurs', async () => {
    const page = {
      async waitForTimeout() {},
      url: () => 'http://localhost:4200/organizations/42',
    };

    await assert.rejects(
      () => assertNoNavigation(page, '/organizations', { settleMs: 10 }),
      (err) => err instanceof Error && err.message.includes('/organizations') && err.message.includes('/organizations/42'),
    );
  });

  test('throws error produced by defectFn when provided', async () => {
    const page = {
      async waitForTimeout() {},
      url: () => 'http://localhost:4200/contacts/99',
    };
    class CustomDefect extends Error {
      constructor(msg) {
        super(msg);
        this.name = 'Defect';
      }
    }

    await assert.rejects(
      () => assertNoNavigation(page, '/contacts', {
        settleMs: 10,
        defectFn: (msg) => new CustomDefect(msg),
      }),
      (err) => err instanceof CustomDefect && err.message.includes('/contacts/99'),
    );
  });
});
