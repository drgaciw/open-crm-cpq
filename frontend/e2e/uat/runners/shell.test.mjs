import assert from 'node:assert/strict';
import test from 'node:test';
import { runShell } from './shell.mjs';

function createReport() {
  const entries = [];
  return {
    entries,
    pass(id, detail = '', extra = {}) { entries.push({ status: 'pass', id, detail, extra }); },
    fail(id, detail = '', extra = {}) { entries.push({ status: 'fail', id, detail, extra }); },
    blocked(id, detail = '', extra = {}) { entries.push({ status: 'blocked', id, detail, extra }); },
    gap(id, detail = '', extra = {}) { entries.push({ status: 'gap', id, detail, extra }); },
    inconclusive(id, detail = '', extra = {}) { entries.push({ status: 'inconclusive', id, detail, extra }); },
  };
}

function createFakeShellPage({
  heading = 'Accounts',
  subtitle = 'Manage customer accounts',
  sidebarInMainNav = true,
  sidebarTarget = '/organizations',
  headerButtons = {},
  searchPlaceholder = 'Search accounts...',
  columns = ['Name', 'Industry'],
  cards = {},
  selectedTab = null,
} = {}) {
  let currentUrl = 'about:blank';
  let activeTab = selectedTab;
  const stats = {
    gotos: [],
    moreMenuClicks: 0,
    sidebarLinkClicks: [],
    menuItemClicks: [],
    buttonClicks: [],
    tabClicks: [],
  };

  function emptyLocator() {
    return {
      first() { return this; },
      filter() { return this; },
      getByRole() { return emptyLocator(); },
      locator() { return emptyLocator(); },
      async count() { return 0; },
      async isVisible() { return false; },
      async waitFor({ state } = {}) {
        if (state === 'detached') return;
        throw new Error('empty locator not visible');
      },
      async click() {},
      async innerText() { return ''; },
      async allInnerTexts() { return []; },
    };
  }

  const page = {
    stats,
    url() { return currentUrl; },
    async goto(url) {
      const parsed = new URL(url);
      stats.gotos.push(parsed.pathname);
      currentUrl = url;
      activeTab = selectedTab;
    },
    async waitForLoadState() {},
    async waitForURL(predicate) {
      const parsed = new URL(currentUrl);
      if (!predicate(parsed)) {
        throw new Error(`URL ${currentUrl} did not match predicate`);
      }
    },
    keyboard: {
      async press() {},
    },
    getByTestId(testId) {
      if (testId === 'nav-more-trigger') {
        return {
          async click() { stats.moreMenuClicks++; },
        };
      }
      return emptyLocator();
    },
    getByText(text) {
      return {
        first() { return this; },
        async waitFor() {
          if (text !== subtitle) throw new Error(`text "${text}" not visible`);
        },
        async isVisible() { return text === subtitle; },
      };
    },
    locator(selector) {
      if (selector === 'main#main-content, main') {
        return {
          first() { return this; },
          getByRole(role) {
            if (role === 'columnheader') {
              return {
                first() { return this; },
                async waitFor() {
                  if (!columns.length) throw new Error('no columns');
                },
                async allInnerTexts() { return columns; },
              };
            }
            return emptyLocator();
          },
        };
      }
      if (selector === 'mat-card') {
        return {
          filter({ has } = {}) {
            const title = has?._hasText;
            const cardCfg = cards[title];
            return {
              first() { return this; },
              async waitFor() {
                if (!cardCfg) throw new Error(`card "${title}" not found`);
                if (cardCfg.tab && activeTab !== cardCfg.tab) {
                  throw new Error(`card "${title}" requires tab "${cardCfg.tab}", active is "${activeTab}"`);
                }
              },
              async innerText() {
                return cardCfg?.body ?? '';
              },
            };
          },
        };
      }
      if (selector === 'mat-card-title, h2, h3') {
        return {
          filter({ hasText } = {}) {
            return { _hasText: hasText };
          },
        };
      }
      if (selector === 'mat-snack-bar-container') return emptyLocator();
      if (selector.startsWith('.cdk-overlay-pane')) {
        return {
          first() { return this; },
          async waitFor({ state } = {}) {
            if (state === 'detached') return;
          },
        };
      }
      return emptyLocator();
    },
    getByRole(role, { name, level } = {}) {
      if (role === 'heading' && level === 1) {
        return {
          first() { return this; },
          async waitFor() {},
          async innerText() { return heading; },
        };
      }
      if (role === 'navigation') {
        return {
          getByRole(innerRole, { name: linkName } = {}) {
            if (innerRole === 'link') {
              return {
                async count() { return sidebarInMainNav ? 1 : 0; },
                async click() {
                  stats.sidebarLinkClicks.push(linkName);
                  currentUrl = `http://localhost:4200${sidebarTarget}`;
                },
              };
            }
            return emptyLocator();
          },
        };
      }
      if (role === 'menuitem') {
        return {
          async click() {
            stats.menuItemClicks.push(name);
            currentUrl = `http://localhost:4200${sidebarTarget}`;
          },
        };
      }
      if (role === 'button') {
        const cfg = headerButtons[name];
        return {
          first() { return this; },
          async waitFor() {
            if (!cfg) throw new Error(`button "${name}" not visible`);
          },
          async click() {
            stats.buttonClicks.push(name);
            if (cfg?.navigatesTo) currentUrl = `http://localhost:4200${cfg.navigatesTo}`;
          },
        };
      }
      if (role === 'textbox') {
        return {
          async waitFor() {
            if (name !== searchPlaceholder) throw new Error(`textbox "${name}" not visible`);
          },
        };
      }
      if (role === 'tab') {
        return {
          first() { return this; },
          async waitFor() {},
          async getAttribute(attr) {
            if (attr === 'aria-selected') return activeTab === name ? 'true' : 'false';
            return null;
          },
          async click() {
            stats.tabClicks.push(name);
            activeTab = name;
          },
        };
      }
      if (role === 'dialog') {
        return {
          async count() { return 0; },
        };
      }
      return emptyLocator();
    },
  };

  return page;
}

test('detail shell skips redundant goto across non-navigating actions, search, table, and non-tab cards', async () => {
  const page = createFakeShellPage({
    heading: 'Acme Corp',
    subtitle: 'Customer account',
    headerButtons: {
      Edit: {},
      Archive: {},
    },
    searchPlaceholder: 'Filter items...',
    columns: ['Name', 'Status'],
    cards: {
      'Contact Information': { body: 'Phone Website' },
      'Address': { body: 'City Country' },
      'Quotes': { body: 'No quotes' },
    },
  });
  const report = createReport();
  const spec = {
    id: 'organizations.detail',
    path: '/organizations/:id',
    heading: /.+/,
    subtitle: 'Customer account',
    searchPlaceholder: 'Filter items...',
    actions: [
      { name: 'Edit', in: 'header', navigatesTo: '/organizations/:id/edit' },
      { name: 'Archive', in: 'header' },
    ],
    tables: [{ columns: ['Name', 'Status'] }],
    cards: [
      { title: 'Contact Information', labels: ['Phone', 'Website'] },
      { title: 'Address', labels: ['City', 'Country'] },
      { title: 'Quotes' },
    ],
  };

  const ok = await runShell({ page, report }, spec, { path: '/organizations/42' });

  assert.equal(ok, true);
  assert.deepEqual(report.entries.filter((e) => e.status !== 'pass'), []);
  assert.deepEqual(page.stats.gotos, ['/organizations/42']);
});

test('list shell reloads after sidebar and after navigating action, then reuses for search, table, and cards', async () => {
  const page = createFakeShellPage({
    heading: 'Accounts',
    subtitle: 'Manage customer accounts',
    sidebarInMainNav: true,
    sidebarTarget: '/organizations',
    headerButtons: {
      'New Account': { navigatesTo: '/organizations/new' },
      'Export': {},
    },
    searchPlaceholder: 'Search accounts...',
    columns: ['Name', 'Industry'],
    cards: {
      'Summary': { body: 'Total accounts' },
    },
  });
  const report = createReport();
  const spec = {
    id: 'organizations',
    path: '/organizations',
    heading: 'Accounts',
    subtitle: 'Manage customer accounts',
    sidebar: 'Accounts',
    searchPlaceholder: 'Search accounts...',
    actions: [
      { name: 'New Account', in: 'header', navigatesTo: '/organizations/new' },
      { name: 'Export', in: 'header' },
    ],
    tables: [{ columns: ['Name', 'Industry'] }],
    cards: [{ title: 'Summary', labels: ['Total accounts'] }],
  };

  const ok = await runShell({ page, report }, spec);

  assert.equal(ok, true);
  assert.deepEqual(report.entries.filter((e) => e.status !== 'pass'), []);
  // 1: heading -> /organizations (subtitle reuses)
  // 2: sidebar -> /dashboard (clicks Accounts -> /organizations, marks reload required)
  // 3: action.New Account -> /organizations (navigates to /organizations/new, marks reload required)
  // 4: action.Export -> /organizations (reused by search, table.columns, card.Summary)
  assert.deepEqual(page.stats.gotos, [
    '/organizations',
    '/dashboard',
    '/organizations',
    '/organizations',
  ]);
  assert.deepEqual(page.stats.sidebarLinkClicks, ['Accounts']);
  assert.equal(page.stats.moreMenuClicks, 0);
});

test('sidebar falls back to More menu when destination is not in main navigation', async () => {
  const page = createFakeShellPage({
    heading: 'Price Books',
    sidebarInMainNav: false,
    sidebarTarget: '/price-books',
  });
  const report = createReport();
  const spec = {
    id: 'price-books',
    path: '/price-books',
    heading: 'Price Books',
    sidebar: 'Price Books',
  };

  const ok = await runShell({ page, report }, spec);

  assert.equal(ok, true);
  assert.deepEqual(report.entries.filter((e) => e.status !== 'pass'), []);
  assert.equal(page.stats.moreMenuClicks, 1);
  assert.deepEqual(page.stats.menuItemClicks, ['Price Books']);
  assert.deepEqual(page.stats.sidebarLinkClicks, []);
});

test('tab-switching cards still reload via goto, while non-tab cards reuse when clean on path', async () => {
  const page = createFakeShellPage({
    heading: 'Quote #1',
    cards: {
      'Quote header': { body: 'Header info' },
      'Quote details': { tab: 'Pricing', body: 'Status Deal' },
      'Summary A': { body: 'Summary A text' },
      'Summary B': { body: 'Summary B text' },
    },
  });
  const report = createReport();
  const spec = {
    id: 'quotes.detail',
    path: '/quotes/:id',
    heading: /.+/,
    cards: [
      { title: 'Quote header', labels: ['Header info'] },
      { title: 'Quote details', tab: 'Pricing', labels: ['Status', 'Deal'] },
      { title: 'Summary A', labels: ['Summary A text'] },
      { title: 'Summary B', labels: ['Summary B text'] },
    ],
  };

  const ok = await runShell({ page, report }, spec, { path: '/quotes/1' });

  assert.equal(ok, true);
  assert.deepEqual(report.entries.filter((e) => e.status !== 'pass'), []);
  // 1: heading -> /quotes/1 (reused by Quote header)
  // 2: Quote details (tab: 'Pricing') -> /quotes/1 + selectTab('Pricing'), invalidates clean state
  // 3: Summary A (after tab switch) -> /quotes/1 (reused by Summary B)
  assert.deepEqual(page.stats.gotos, ['/quotes/1', '/quotes/1', '/quotes/1']);
  assert.deepEqual(page.stats.tabClicks, ['Pricing']);
});

test('reloads via goto after a failed check', async () => {
  const page = createFakeShellPage({
    heading: 'Accounts',
    searchPlaceholder: 'DIFFERENT PLACEHOLDER',
    columns: ['Name', 'Industry'],
  });
  const report = createReport();
  const spec = {
    id: 'organizations',
    path: '/organizations',
    heading: 'Accounts',
    searchPlaceholder: 'Search accounts...',
    tables: [{ columns: ['Name', 'Industry'] }],
  };

  const ok = await runShell({ page, report }, spec);

  assert.equal(ok, true);
  assert.equal(report.entries.find((e) => e.id === 'organizations.shell.search')?.status, 'fail');
  assert.equal(report.entries.find((e) => e.id === 'organizations.shell.table.columns')?.status, 'pass');
  // 1: heading -> /organizations (reused by search which fails)
  // 2: table.columns reloads fresh after failure
  assert.deepEqual(page.stats.gotos, ['/organizations', '/organizations']);
});

test('lazily navigates once when --only skips .heading', async () => {
  const page = createFakeShellPage({
    heading: 'Accounts',
    searchPlaceholder: 'Search accounts...',
    columns: ['Name', 'Industry'],
  });
  const report = createReport();
  const spec = {
    id: 'organizations',
    path: '/organizations',
    heading: 'Accounts',
    searchPlaceholder: 'Search accounts...',
    tables: [{ columns: ['Name', 'Industry'] }],
  };

  const ok = await runShell(
    { page, report, only: ['organizations.shell.search', 'organizations.shell.table'] },
    spec,
  );

  assert.equal(ok, true);
  assert.deepEqual(report.entries.filter((e) => e.status !== 'pass'), []);
  assert.equal(report.entries.length, 2);
  assert.deepEqual(page.stats.gotos, ['/organizations']);
});
