import { test } from 'node:test';
import assert from 'node:assert/strict';
import suite from './asset-lifecycle.mjs';

function createMockPage({
  primaryAssetsLink = false,
  stateText = 'Viewing assets requires the InstalledBase.Read role.',
} = {}) {
  let currentUrl = 'about:blank';
  let moreMenuOpen = false;
  const actions = [];

  const emptyLocator = {
    count: async () => 0,
    first: () => emptyLocator,
    waitFor: async () => {},
    isVisible: async () => false,
    click: async () => {
      throw new Error('empty locator clicked');
    },
    getByRole: () => emptyLocator,
    or: (other) => other,
  };

  function makeRoleLocator(role, options = {}, { scopedToMainNav = false } = {}) {
    if (role === 'navigation' && options.name === 'Main navigation') {
      return {
        waitFor: async () => {
          if (!currentUrl.endsWith('/dashboard')) {
            throw new Error(`Main navigation not visible on ${currentUrl}`);
          }
        },
        getByRole: (childRole, childOptions = {}) =>
          makeRoleLocator(childRole, childOptions, { scopedToMainNav: true }),
      };
    }

    if (role === 'link' && options.name === 'Assets' && options.exact === true) {
      return {
        count: async () => (primaryAssetsLink ? 1 : 0),
        click: async () => {
          if (!primaryAssetsLink) {
            throw new Error(
              'locator.click: Timeout exceeded waiting for getByRole("link", { name: "Assets", exact: true })',
            );
          }
          actions.push(scopedToMainNav ? 'click:nav-link:Assets' : 'click:link:Assets');
          currentUrl = 'http://localhost:4200/assets';
        },
      };
    }

    if (role === 'menuitem' && options.name === 'Assets' && options.exact === true) {
      return {
        click: async () => {
          if (!moreMenuOpen) {
            throw new Error('Assets menuitem is not open; click nav-more-trigger first');
          }
          moreMenuOpen = false;
          actions.push('click:menuitem:Assets');
          currentUrl = 'http://localhost:4200/assets';
        },
      };
    }

    if (role === 'heading' && options.name === 'Assets' && options.exact === true) {
      return {
        waitFor: async () => {
          if (!currentUrl.endsWith('/assets')) {
            throw new Error(`expected /assets heading, on ${currentUrl}`);
          }
        },
      };
    }

    if (role === 'table' && options.name === 'Assets' && options.exact === true) {
      return {
        first: () => ({
          waitFor: async () => {
            throw new Error('table not rendered');
          },
        }),
      };
    }

    return emptyLocator;
  }

  const page = {
    actions,
    url: () => currentUrl,
    goto: async (url) => {
      currentUrl = url;
      moreMenuOpen = false;
      actions.push(`goto:${new URL(url).pathname}`);
    },
    waitForLoadState: async () => {},
    waitForURL: async (pattern) => {
      if (pattern === '**/assets' && !currentUrl.endsWith('/assets')) {
        throw new Error(`waitForURL("**/assets") failed at ${currentUrl}`);
      }
    },
    getByTestId: (id) => {
      if (id === 'nav-more-trigger') {
        return {
          click: async () => {
            moreMenuOpen = true;
            actions.push('click:nav-more-trigger');
          },
        };
      }
      return emptyLocator;
    },
    getByRole: (role, options = {}) => makeRoleLocator(role, options),
    getByText: (pattern) => {
      const locator = {
        or: () => locator,
        first: () => ({
          waitFor: async () => {
            if (!currentUrl.endsWith('/assets')) {
              throw new Error(`state text checked off /assets (${currentUrl})`);
            }
            const matches = pattern instanceof RegExp ? pattern.test(stateText) : stateText.includes(pattern);
            if (!matches) throw new Error(`rendered state "${stateText}" did not match ${pattern}`);
          },
        }),
      };
      return locator;
    },
    locator: () => emptyLocator,
    keyboard: { press: async () => {} },
  };

  return page;
}

async function observe(id, { api = {}, page = createMockPage() } = {}) {
  const outcomes = [];
  const report = Object.fromEntries(
    ['pass', 'fail', 'blocked', 'gap', 'inconclusive'].map((kind) => [
      kind,
      (name, detail) => outcomes.push({ kind, name, detail }),
    ]),
  );
  await suite.run({ page, api, report, only: [id], runId: 'unit' });
  assert.equal(outcomes.length, 1);
  return { outcome: outcomes[0], page };
}

test('installed-base-nav opens More menu and clicks Assets menuitem when Assets is in MORE_NAV_ITEMS', async () => {
  const { outcome, page } = await observe('asset-lifecycle.ui.installed-base-nav', {
    page: createMockPage({ primaryAssetsLink: false }),
  });
  assert.equal(outcome.kind, 'pass', `expected pass, got ${outcome.kind}: ${outcome.detail}`);
  assert.deepEqual(page.actions, [
    'goto:/dashboard',
    'click:nav-more-trigger',
    'click:menuitem:Assets',
  ]);
});

test('installed-base-nav clicks primary Assets link directly when present in Main navigation', async () => {
  const { outcome, page } = await observe('asset-lifecycle.ui.installed-base-nav', {
    page: createMockPage({ primaryAssetsLink: true }),
  });
  assert.equal(outcome.kind, 'pass', `expected pass, got ${outcome.kind}: ${outcome.detail}`);
  assert.deepEqual(page.actions, [
    'goto:/dashboard',
    'click:nav-link:Assets',
  ]);
});

test('asset read probes report blocked on HTTP 403 (intentional dev-mode InstalledBase.Read gate)', async () => {
  const forbiddenApi = {
    get: async () => {
      throw Object.assign(new Error('forbidden'), { status: 403 });
    },
  };
  for (const id of [
    'asset-lifecycle.api.assets-up',
    'asset-lifecycle.api.history-shape',
    'asset-lifecycle.api.reports-up',
  ]) {
    const { outcome } = await observe(id, { api: forbiddenApi });
    assert.equal(outcome.kind, 'blocked', `${id} should be blocked on 403`);
    assert.match(outcome.detail, /HTTP 403/);
  }
});

test('asset read probes pass on valid shaped responses', async () => {
  const api = {
    get: async (path) => {
      if (path.includes('/upcoming-renewals')) return { accountId: 'uat-alm', assets: [] };
      if (path.includes('/churn')) return { accountId: 'uat-alm', events: [] };
      return [];
    },
  };
  for (const id of [
    'asset-lifecycle.api.assets-up',
    'asset-lifecycle.api.history-shape',
    'asset-lifecycle.api.reports-up',
  ]) {
    const { outcome } = await observe(id, { api });
    assert.equal(outcome.kind, 'pass', `${id} should pass on valid shape`);
  }
});

test('unexercised hold, null-start, and type-safety checks remain blocked', async () => {
  for (const id of [
    'asset-lifecycle.hold.armed',
    'asset-lifecycle.null-start.unit-gate',
    'asset-lifecycle.type-safety.contract-parity',
  ]) {
    const { outcome } = await observe(id);
    assert.equal(outcome.kind, 'blocked');
  }
});
