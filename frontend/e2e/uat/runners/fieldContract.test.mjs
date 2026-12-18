import assert from 'node:assert/strict';
import test from 'node:test';
import { runFieldContract } from './fieldContract.mjs';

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

/**
 * Minimal Playwright Page fake implementing just the locator/navigation primitives used by
 * `openForm`, `runFieldContract`, `fields.mjs`, `overlays.mjs`, and `health.mjs`.
 */
function createFakePage({
  scopeKind = 'page',
  heading = 'New Account',
  fields = {},
  submitEnabled = false,
  dialogClosesOnEscape = false,
} = {}) {
  let currentUrl = 'about:blank';
  let dialogOpen = false;
  let selectOpenFor = null;
  let activeValues = {};
  let touched = new Set();

  const stats = {
    gotos: [],
    openActionClicks: [],
    tabClicks: [],
    escapes: 0,
    selectEscapes: 0,
  };

  function resetFormState() {
    activeValues = {};
    touched = new Set();
    for (const [label, cfg] of Object.entries(fields)) {
      if (cfg.default !== undefined) activeValues[label] = cfg.default;
      else if (cfg.kind === 'checkbox') activeValues[label] = false;
      else activeValues[label] = '';
    }
  }

  function findFieldByName(name) {
    return Object.entries(fields).find(([label, cfg]) => (cfg.ariaLabel ?? label) === name);
  }

  function makeControlLocator(role, name) {
    const entry = findFieldByName(name);
    const label = entry?.[0];
    const cfg = entry?.[1];
    return {
      first() { return this; },
      async count() { return cfg && !cfg.absent ? 1 : 0; },
      async waitFor({ state } = {}) {
        if (state === 'visible' && (!cfg || cfg.absent)) {
          throw new Error(`control "${name}" (${role}) not visible`);
        }
      },
      async getAttribute(attr) {
        if (attr === 'placeholder') return cfg?.placeholder ?? null;
        return null;
      },
      async inputValue() {
        return String(activeValues[label] ?? '');
      },
      async isChecked() {
        return Boolean(activeValues[label]);
      },
      async fill(val) {
        activeValues[label] = val;
      },
      async click() {
        if (cfg?.kind === 'checkbox') activeValues[label] = !activeValues[label];
      },
      async focus() {},
      _role: role,
      _name: name,
    };
  }

  function makeFormFieldLocator(inner) {
    const entry = findFieldByName(inner._name);
    const label = entry?.[0];
    const cfg = entry?.[1];
    return {
      first() { return this; },
      async click() {
        if (cfg?.kind === 'select') selectOpenFor = label;
      },
      locator(selector) {
        if (selector === '.mat-mdc-select-value') {
          return {
            async textContent() { return String(activeValues[label] ?? ''); },
          };
        }
        if (selector === 'mat-error') {
          return {
            first() { return this; },
            async waitFor() {
              const err = cfg?.errorWhen?.(activeValues[label], touched.has(label));
              if (!err) throw new Error('no mat-error');
            },
            async innerText() {
              return cfg?.errorWhen?.(activeValues[label], touched.has(label)) ?? '';
            },
          };
        }
        return emptyLocator();
      },
    };
  }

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

  function makeScopeLocator(kind) {
    const isVisibleNow = () => {
      if (kind === 'dialog') return dialogOpen;
      return currentUrl !== 'about:blank';
    };
    return {
      page() { return page; },
      first() { return this; },
      filter() { return this; },
      async waitFor({ state } = {}) {
        if (state === 'visible' && !isVisibleNow()) {
          throw new Error(`${kind} scope not visible`);
        }
      },
      async isVisible() {
        return isVisibleNow();
      },
      getByRole(role, { name } = {}) {
        if (role === 'button') {
          return {
            first() { return this; },
            async isEnabled() {
              if (typeof submitEnabled === 'function') return submitEnabled(activeValues, touched);
              return Boolean(submitEnabled);
            },
            async isVisible() { return isVisibleNow(); },
            async click() {
              if (kind === 'dialog' && /^(Cancel|Close|Keep)$/.test(String(name))) {
                dialogOpen = false;
              }
            },
          };
        }
        return makeControlLocator(role, name);
      },
      locator(selector) {
        if (selector === 'mat-form-field') {
          return {
            filter({ has } = {}) {
              return makeFormFieldLocator(has);
            },
          };
        }
        return emptyLocator();
      },
    };
  }

  const page = {
    stats,
    setUrl(url) { currentUrl = url; },
    closeDialog() { dialogOpen = false; },
    url() { return currentUrl; },
    async goto(url) {
      stats.gotos.push(new URL(url).pathname);
      currentUrl = url;
      dialogOpen = false;
      selectOpenFor = null;
      resetFormState();
    },
    async waitForLoadState() {},
    keyboard: {
      async press(key) {
        if (key === 'Escape') {
          stats.escapes++;
          if (selectOpenFor) {
            stats.selectEscapes++;
            touched.add(selectOpenFor);
            selectOpenFor = null;
            if (dialogClosesOnEscape) dialogOpen = false;
          } else if (dialogOpen) {
            dialogOpen = false;
          }
        }
        if (key === 'Tab') {
          // Mark all fields touched on Tab for validator simulation
          for (const label of Object.keys(fields)) touched.add(label);
        }
      },
    },
    locator(selector) {
      if (selector === 'main#main-content, main') return makeScopeLocator('page');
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
    getByRole(role, { name } = {}) {
      if (role === 'dialog') {
        return {
          first() { return makeScopeLocator('dialog'); },
          filter() { return makeScopeLocator('dialog'); },
          async count() { return dialogOpen ? 1 : 0; },
        };
      }
      if (role === 'heading') {
        return {
          filter() { return this; },
          first() { return this; },
          async innerText() { return heading; },
        };
      }
      if (role === 'tab') {
        return {
          first() { return this; },
          async click() { stats.tabClicks.push(name); },
        };
      }
      if (role === 'button') {
        return {
          first() { return this; },
          async click() {
            stats.openActionClicks.push(name);
            if (scopeKind === 'dialog') {
              dialogOpen = true;
              resetFormState();
            }
          },
        };
      }
      if (role === 'option') {
        const cfg = selectOpenFor ? fields[selectOpenFor] : null;
        return {
          first() { return this; },
          async waitFor() {
            if (!selectOpenFor || !cfg?.options) throw new Error('select options not open');
          },
          async allInnerTexts() {
            return cfg.options;
          },
          async click() {
            if (selectOpenFor) {
              activeValues[selectOpenFor] = name;
              selectOpenFor = null;
            }
          },
        };
      }
      return makeControlLocator(role, name);
    },
  };

  return page;
}

test('page form reuses a single openForm load across all read-only checks', async () => {
  const page = createFakePage({
    scopeKind: 'page',
    heading: 'New Account',
    fields: {
      'Account Name': { kind: 'input', placeholder: 'Enter name' },
      'Industry': { kind: 'select', default: 'None', options: ['None', 'Technology', 'Finance'] },
      'Type': { kind: 'select', default: 'PROSPECT', options: ['PROSPECT', 'CUSTOMER'] },
      'City': { kind: 'input' },
      'Internal Code': { kind: 'input', absent: true },
    },
  });
  const report = createReport();
  const spec = { id: 'organizations', path: '/organizations' };
  const form = {
    id: 'organization',
    scope: { kind: 'page' },
    open: { path: '/organizations/new' },
    submit: { name: 'Create' },
    modes: { create: { path: '/organizations/new', heading: 'New Account', submit: 'Create' } },
    fields: [
      { label: 'Account Name', kind: 'input', required: true, placeholder: 'Enter name' },
      {
        label: 'Industry', kind: 'select', default: 'None',
        options: [{ label: 'None', value: '' }, { label: 'Technology', value: 'Technology' }, { label: 'Finance', value: 'Finance' }],
      },
      {
        label: 'Type', kind: 'select', default: 'PROSPECT',
        options: [{ label: 'PROSPECT', value: 'PROSPECT' }, { label: 'CUSTOMER', value: 'CUSTOMER' }],
      },
      { label: 'City', kind: 'input' },
      { label: 'Internal Code', kind: 'input', editOnly: true },
    ],
  };

  await runFieldContract({ page, report }, spec, form);

  const failed = report.entries.filter((e) => e.status !== 'pass');
  assert.deepEqual(failed, []);
  assert.equal(page.stats.gotos.length, 1, `expected 1 goto for read-only page form, got ${page.stats.gotos.length}`);
  assert.deepEqual(
    report.entries.map((e) => e.id),
    [
      'organizations.form.organization.opens',
      'organizations.form.organization.submit.gated-when-empty',
      'organizations.field.Account Name.present',
      'organizations.field.Industry.present',
      'organizations.field.Industry.default',
      'organizations.field.Industry.options',
      'organizations.field.Type.present',
      'organizations.field.Type.default',
      'organizations.field.Type.options',
      'organizations.field.City.present',
      'organizations.field.Internal Code.absent-on-create',
    ],
  );
});

test('dialog form reuses open dialog across read-only checks including select options', async () => {
  const page = createFakePage({
    scopeKind: 'dialog',
    fields: {
      'Name': { kind: 'input' },
      'Selection type': { kind: 'select', default: '', options: ['Single', 'Multiple'] },
      'Min selections': { kind: 'number', default: '0' },
    },
  });
  const report = createReport();
  const spec = { id: 'catalog.option-group', path: '/catalog/1' };
  const form = {
    id: 'new-option-group',
    scope: { kind: 'dialog', title: 'New option group' },
    open: { tab: 'Options', action: 'Create group' },
    submit: { name: 'Create' },
    fields: [
      { label: 'Name', kind: 'input', required: true },
      {
        label: 'Selection type', kind: 'select', required: true, default: '',
        options: [{ label: 'Single', value: 'SINGLE' }, { label: 'Multiple', value: 'MULTIPLE' }],
      },
      { label: 'Min selections', kind: 'number', default: '0' },
    ],
  };

  await runFieldContract({ page, report }, spec, form);

  assert.deepEqual(report.entries.filter((e) => e.status !== 'pass'), []);
  assert.equal(page.stats.gotos.length, 1, `expected 1 goto for read-only dialog form, got ${page.stats.gotos.length}`);
  assert.deepEqual(page.stats.openActionClicks, ['Create group']);
  assert.deepEqual(page.stats.tabClicks, ['Options']);
  assert.equal(page.stats.selectEscapes, 1, 'selectOptions should press Escape once without closing dialog');
  assert.equal(page.stats.escapes, 3, '2 Escapes from initial openForm closeStrayOverlays + 1 from selectOptions');
});

test('dialog form re-opens cleanly if dialog closes unexpectedly during select options', async () => {
  const page = createFakePage({
    scopeKind: 'dialog',
    dialogClosesOnEscape: true,
    fields: {
      'Selection type': { kind: 'select', default: '', options: ['Single', 'Multiple'] },
      'Min selections': { kind: 'number', default: '0' },
    },
  });
  const report = createReport();
  const spec = { id: 'catalog.option-group', path: '/catalog/1' };
  const form = {
    id: 'new-option-group',
    scope: { kind: 'dialog', title: 'New option group' },
    open: { tab: 'Options', action: 'Create group' },
    submit: { name: 'Create' },
    fields: [
      {
        label: 'Selection type', kind: 'select', default: '',
        options: [{ label: 'Single', value: 'SINGLE' }, { label: 'Multiple', value: 'MULTIPLE' }],
      },
      { label: 'Min selections', kind: 'number', default: '0' },
    ],
  };

  await runFieldContract({ page, report }, spec, form);

  assert.deepEqual(report.entries.filter((e) => e.status !== 'pass'), []);
  // 1 for opens (+ Selection type present/default/options), then Escape closed dialog so Min selections re-opens once
  assert.equal(page.stats.gotos.length, 2);
  assert.equal(page.stats.openActionClicks.length, 2);
});

test('lazily opens form once when --only skips .opens', async () => {
  const page = createFakePage({
    scopeKind: 'page',
    fields: {
      'City': { kind: 'input', default: 'Austin' },
      'Country': { kind: 'input', default: 'USA' },
    },
  });
  const report = createReport();
  const spec = { id: 'organizations', path: '/organizations' };
  const form = {
    id: 'organization',
    scope: { kind: 'page' },
    open: { path: '/organizations/new' },
    submit: { name: 'Create' },
    fields: [
      { label: 'City', kind: 'input', default: 'Austin' },
      { label: 'Country', kind: 'input', default: 'USA' },
    ],
  };

  await runFieldContract({ page, report, only: ['organizations.field.'] }, spec, form);

  assert.deepEqual(report.entries.filter((e) => e.status !== 'pass'), []);
  assert.equal(report.entries.length, 4);
  assert.equal(page.stats.gotos.length, 1, 'should lazily open once and reuse across filtered field checks');
});

test('validator checks always force fresh openForm and invalidate liveScope for subsequent checks', async () => {
  const page = createFakePage({
    scopeKind: 'page',
    fields: {
      'Name': {
        kind: 'input',
        errorWhen: (val, isTouched) => (isTouched && !val ? 'Name is required' : null),
      },
      'Price': {
        kind: 'number',
        errorWhen: (val, isTouched) => (isTouched && Number(val) < 0 ? 'Must be >= 0' : null),
      },
      'Notes': { kind: 'input', default: '' },
      'Region': { kind: 'input', default: 'NA' },
    },
    submitEnabled: (vals) => Boolean(vals['Name']) && Number(vals['Price'] || 0) >= 0,
  });
  const report = createReport();
  const spec = { id: 'quotes', path: '/quotes' };
  const form = {
    id: 'quote',
    scope: { kind: 'page' },
    open: { path: '/quotes/new' },
    submit: { name: 'Create' },
    fields: [
      {
        label: 'Name', kind: 'input', required: true, sample: 'Acme',
        validators: [{ kind: 'required', sample: '', expectError: 'Name is required' }],
      },
      {
        label: 'Price', kind: 'number',
        validators: [
          { kind: 'min', sample: '-5', expectError: 'Must be >= 0' },
          { kind: 'min2', sample: '-1', expectError: 'Must be >= 0' },
        ],
      },
      { label: 'Notes', kind: 'input', default: '' },
      { label: 'Region', kind: 'input', default: 'NA' },
    ],
  };

  await runFieldContract({ page, report }, spec, form);

  assert.deepEqual(report.entries.filter((e) => e.status !== 'pass'), []);
  // Load 1: opens -> reused by gated-when-empty + Name.present
  // Load 2: Name.validator.required (forced reload, invalidates liveScope)
  // Load 3: Price.present (re-opens after validator invalidation)
  // Load 4: Price.validator.min (forced reload, invalidates liveScope)
  // Load 5: Price.validator.min2 (forced reload, invalidates liveScope)
  // Load 6: Notes.present (re-opens after validator invalidation -> reused by Notes.default, Region.present, Region.default)
  assert.equal(page.stats.gotos.length, 6);
});

test('failed read-only check invalidates liveScope so the next check reloads fresh', async () => {
  const page = createFakePage({
    scopeKind: 'page',
    fields: {
      'First': { kind: 'input', default: 'WRONG' },
      'Second': { kind: 'input', default: 'OK' },
    },
  });
  const report = createReport();
  const spec = { id: 'orgs', path: '/orgs' };
  const form = {
    id: 'org',
    scope: { kind: 'page' },
    open: { path: '/orgs/new' },
    fields: [
      { label: 'First', kind: 'input', default: 'EXPECTED' },
      { label: 'Second', kind: 'input', default: 'OK' },
    ],
  };

  await runFieldContract({ page, report }, spec, form);

  assert.equal(report.entries.find((e) => e.id === 'orgs.field.First.default')?.status, 'fail');
  assert.equal(report.entries.find((e) => e.id === 'orgs.field.Second.present')?.status, 'pass');
  assert.equal(report.entries.find((e) => e.id === 'orgs.field.Second.default')?.status, 'pass');
  // Load 1: opens (+ First.present + First.default which fails and invalidates liveScope)
  // Load 2: Second.present (fresh reload -> reused by Second.default)
  assert.equal(page.stats.gotos.length, 2);
});

test('page form re-opens if pathname drifts off expectedPath between read-only checks', async () => {
  const page = createFakePage({
    scopeKind: 'page',
    fields: {
      'First': { kind: 'input', default: 'A' },
      'Second': { kind: 'input', default: 'B' },
    },
  });
  // Simulate an unexpected route change right after First.default reads its value
  const origGetByRole = page.getByRole.bind(page);
  let drifted = false;
  const origLocator = page.locator.bind(page);
  page.locator = (selector) => {
    const loc = origLocator(selector);
    if (selector === 'main#main-content, main') {
      const origScopeGetByRole = loc.getByRole.bind(loc);
      loc.getByRole = (role, opts) => {
        const ctrl = origScopeGetByRole(role, opts);
        if (opts?.name === 'First' && !drifted) {
          const origInputValue = ctrl.inputValue.bind(ctrl);
          ctrl.inputValue = async () => {
            const val = await origInputValue();
            drifted = true;
            page.setUrl('http://localhost:4200/somewhere-else');
            return val;
          };
        }
        return ctrl;
      };
    }
    return loc;
  };
  page.getByRole = origGetByRole;

  const report = createReport();
  const spec = { id: 'orgs', path: '/orgs' };
  const form = {
    id: 'org',
    scope: { kind: 'page' },
    open: { path: '/orgs/new' },
    fields: [
      { label: 'First', kind: 'input', default: 'A' },
      { label: 'Second', kind: 'input', default: 'B' },
    ],
  };

  await runFieldContract({ page, report }, spec, form);

  assert.deepEqual(report.entries.filter((e) => e.status !== 'pass'), []);
  // Load 1: opens (+ First.present + First.default which drifted URL)
  // Load 2: Second.present detected pathname !== '/orgs/new' and reloaded -> reused by Second.default
  assert.equal(page.stats.gotos.length, 2);
});
