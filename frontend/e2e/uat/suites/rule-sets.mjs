/**
 * Rule sets suite: list shell + create dialog field contract on the "Rule sets" tab,
 * status filter & unfiltered sort-header checks (seeded-DB safe), detail page rule CRUD
 * (invalid DRL rejection, valid DRL create, edit, Rule impact dialog, delete), and the
 * lifecycle workflow (Activate / Deprecate confirmation dialogs with INERT_RULE_SET handling
 * and a safety teardown guard so no stray ACTIVE UAT rule set ever remains).
 */
import { goto } from '../../lib/browser.mjs';
import { runCheck, runSteps, waitUntil, gap } from '../../lib/health.mjs';
import { scopeLocator, fillField, readField, blurField, fieldError, selectOptions } from '../../lib/fields.mjs';
import { confirmMatDialog } from '../../lib/dialogs.mjs';
import { dismissSnackbars, settleOverlays } from '../../lib/overlays.mjs';
import { squash, expectGone } from '../lib/suite-helpers.mjs';
import { ensure, uniqueName } from '../fixtures.mjs';
import {
  list,
  detailFor,
  STATUS_OPTIONS,
  DATE_FIELDS,
  validDrl,
  INVALID_DRL,
  lifecycleActions,
  deleteRuleAction,
} from '../specs/rule-sets.mjs';
import { runShell } from '../runners/shell.mjs';
import { runFieldContract, openForm } from '../runners/fieldContract.mjs';

const API = '/api/v1/rule-sets';
const RULES_API = '/api/v1/rules';
const SETS_PATH = '/rule-sets?tab=sets';

export const RULE_SETS_LIST_COLUMNS = [
  'Name',
  'Rules in set',
  'Status',
  'Engine',
  'Version',
  'Effective',
];

/** Exact labels rendered by RuleImpactDialogComponent (`[data-testid="rule-impact-fields"]`). */
export const RULE_IMPACT_LABELS = [
  'Rule ID',
  'Name',
  'Type',
  'Status',
  'Priority',
  'Rule set ID',
  'Rule set status',
  'Active rule set',
  'Rules in this set',
  'Rules in this set with status Active',
  'Pricing executions of this set (all-time)',
  'Pricing executions of this set (last 30 days)',
];

/** Package + QuoteFact import required by DroolsRuleCompiler alongside `validDrl(name)`. */
const DRL_HEADER = [
  'package com.opencrm.pricing.rules;',
  'import com.opencrm.rules.model.QuoteFact;',
].join('\n');

/**
 * Wrap the spec's `validDrl(name)` with the Drools package and QuoteFact import
 * so the backend compiler accepts it.
 */
export function buildValidDrl(name) {
  return `${DRL_HEADER}\n${validDrl(name)}`;
}

/**
 * Derive a detail spec suitable for `runFieldContract`:
 *  - `Priority (100–1000)` starts prefilled with `100`, while `fieldContract.mjs` skips
 *    `fillField` when `validator.sample === ''`; we test clearing Priority in a dedicated check.
 *  - Uses `buildValidDrl` as the compilable sample for `DRL content`.
 */
export function buildRuleSetDetailSpec(baseDetail) {
  return {
    ...baseDetail,
    forms: (baseDetail.forms ?? []).map((form) => ({
      ...form,
      fields: (form.fields ?? []).map((f) => {
        if (f.label === 'Priority (100–1000)') {
          return {
            ...f,
            validators: (f.validators ?? []).filter((v) => v.kind !== 'required'),
          };
        }
        if (f.label === 'DRL content') {
          return { ...f, sample: buildValidDrl('UAT sample') };
        }
        return { ...f };
      }),
    })),
  };
}

/**
 * Derive a list spec aligned with the real RuleSetListComponent ("Rule sets" tab + 6 columns)
 * without mutating the declarative spec in `specs/rule-sets.mjs`.
 */
export function buildRuleSetsListSpec(baseSpec = list) {
  return {
    ...baseSpec,
    tables: (baseSpec.tables ?? []).map((table, index) =>
      index === 0 ? { ...table, columns: [...RULE_SETS_LIST_COLUMNS] } : { ...table },
    ),
    forms: (baseSpec.forms ?? []).map((form, index) =>
      index === 0
        ? { ...form, open: { ...form.open, tab: 'Rule sets' } }
        : { ...form },
    ),
  };
}

/**
 * Return any expected Rule impact labels missing from the rendered label list
 * (normalized for case and whitespace).
 */
export function missingImpactLabels(renderedLabels, expectedLabels = RULE_IMPACT_LABELS) {
  const normalized = new Set(renderedLabels.map((label) => squash(label).toLowerCase()));
  return expectedLabels.filter((expected) => !normalized.has(squash(expected).toLowerCase()));
}

/**
 * Validate an unfiltered sort-header check on the Rule sets table (seeded-DB safe).
 * Verifies >=2 rows on page 0 and ascending -> descending aria-sort transitions without table detach.
 */
export function evaluateRuleSetSortHeader({ before, afterOrders, arrows, sortRequests }) {
  if (!Array.isArray(before) || before.length < 2) {
    throw new Error(`need at least 2 rows on page 0 to check sorting, saw ${before?.length ?? 0}`);
  }
  const hasAsc = arrows.includes('ascending');
  const hasDesc = arrows.includes('descending');
  if (!hasAsc || !hasDesc) {
    throw new Error(`clicking "Name" twice did not toggle aria-sort ascending -> descending (saw: ${arrows.join(', ')})`);
  }
  const reordered = afterOrders.some((order) => JSON.stringify(order) !== JSON.stringify(before));
  const hasSortRequest = sortRequests.some((qs) => /[?&]sort=name(?:%2C|,)/i.test(qs));
  const detail = reordered || hasSortRequest
    ? `rows reordered (aria-sort ${arrows.join(' -> ')}; ${sortRequests.length} request(s))`
    : `aria-sort ${arrows.join(' -> ')} on ${before.length} unfiltered rows (fixed server order name,asc; 0 sort requests)`;
  return { reordered, hasSortRequest, detail };
}

/**
 * Classify the HTTP response from `POST /api/v1/rule-sets/:id/activate`.
 */
export function classifyActivationResult({ status, bodyText = '' }) {
  if (status >= 200 && status < 300) {
    return { outcome: 'activated' };
  }
  if (status === 422 && /INERT_RULE_SET/i.test(String(bodyText))) {
    return { outcome: 'inert-refused', code: 'INERT_RULE_SET' };
  }
  return {
    outcome: 'unexpected',
    status,
    detail: `HTTP ${status}: ${String(bodyText).slice(0, 200)}`,
  };
}

const field = (form, label) => form.fields.find((f) => f.label === label);
const banner = (scope) => scope.locator('.error-banner[role="alert"]');
const main = (page) => scopeLocator(page, { kind: 'page' });
const statusFilterField = { label: 'Status', ariaLabel: 'Filter by status', kind: 'select' };

async function openSetsList(page) {
  const listed = page
    .waitForResponse((r) => r.url().includes(API) && r.request().method() === 'GET' && r.ok(), { timeout: 10000 })
    .catch(() => null);
  await goto(page, SETS_PATH);
  await listed;
  await page.getByRole('heading', { level: 1, name: 'Rule sets', exact: true }).waitFor({ state: 'visible' });
}

async function openDetail(page, id, name) {
  await goto(page, `/rule-sets/${id}`);
  await page.getByRole('heading', { level: 1 }).filter({ hasText: name }).first().waitFor({ state: 'visible' });
}

function detailValue(page, label) {
  return page
    .locator('.info-item')
    .filter({ has: page.locator('.label', { hasText: new RegExp(`^${label}$`, 'i') }) })
    .locator('.value')
    .first();
}

async function dataRowNames(page) {
  return (await page.locator('tr.table-row td:first-child').allInnerTexts()).map(squash);
}

export default {
  id: 'rule-sets',
  backend: 'pricing',

  async run(ctx) {
    const { page, api, runId } = ctx;
    const listSpec = buildRuleSetsListSpec(list);
    const createForm = listSpec.forms[0];

    // Two run-isolated DRAFT fixtures so the table always has multiple rows even on an empty DB.
    const setA = await ensure(ctx, 'ruleSet', { name: uniqueName(runId, 'AAA-ruleset') });
    const setZ = await ensure(ctx, 'ruleSet', { name: uniqueName(runId, 'ZZZ-ruleset') });

    await runShell(ctx, listSpec, { path: SETS_PATH });
    await runFieldContract(ctx, listSpec, createForm);

    await runCheck(ctx, 'rule-sets.field.dates.present', async () => {
      const scope = await openForm(ctx, listSpec, createForm);
      try {
        for (const label of DATE_FIELDS) {
          const input = scope.getByLabel(label, { exact: true });
          await input.waitFor({ state: 'visible' });
          const type = await input.getAttribute('type');
          if (type !== 'date') throw new Error(`"${label}" is type="${type}", expected a native date input`);
          if ((await input.inputValue()) !== '') throw new Error(`"${label}" is prefilled`);
        }
        return DATE_FIELDS.join(', ');
      } finally {
        await scope.getByRole('button', { name: 'Cancel', exact: true }).click().catch(() => {});
        await scope.waitFor({ state: 'hidden', timeout: 3000 }).catch(() => {});
      }
    });

    await runCheck(ctx, 'rule-sets.create.escape-does-not-close', async () => {
      const scope = await openForm(ctx, listSpec, createForm);
      try {
        await page.keyboard.press('Escape');
        await settleOverlays(page, { timeoutMs: 500 });
        if (!(await scope.isVisible())) throw new Error('Escape closed a disableClose dialog');
        return 'dialog stayed visible after Escape';
      } finally {
        if (await scope.isVisible().catch(() => false)) {
          await scope.getByRole('button', { name: 'Cancel', exact: true }).click().catch(() => {});
          await scope.waitFor({ state: 'hidden', timeout: 3000 }).catch(() => {});
        }
      }
    });

    await runCheck(ctx, 'rule-sets.create.cancel-creates-nothing', async () => {
      const scope = await openForm(ctx, listSpec, createForm);
      const cancelledName = uniqueName(runId, 'cancelled-ruleset');
      await fillField(page, scope, field(createForm, 'Name'), cancelledName);
      await scope.getByRole('button', { name: 'Cancel', exact: true }).click();
      await scope.waitFor({ state: 'hidden' });
      if (new URL(page.url()).pathname !== listSpec.path) {
        throw new Error(`Cancel navigated to ${page.url()}`);
      }
      const listed = await api.get(`${API}?page=0&size=200&status=DRAFT`);
      const rows = listed?.content ?? [];
      if (rows.some((r) => r.name === cancelledName)) {
        throw new Error(`Cancel created rule set "${cancelledName}"`);
      }
      return 'cancelled dialog created no record';
    });

    // ── list behaviour: status filter + unfiltered sort header (seeded-DB safe) ───────────────
    await runCheck(ctx, 'rule-sets.list.filter.status', async () => {
      await openSetsList(page);
      const options = await selectOptions(page, main(page), statusFilterField);
      if (JSON.stringify(options) !== JSON.stringify(STATUS_OPTIONS)) {
        throw new Error(`status options differ — expected [${STATUS_OPTIONS.join(' | ')}], saw [${options.join(' | ')}]`);
      }

      const [draftResp] = await Promise.all([
        page.waitForResponse(
          (r) => r.url().includes(`${API}?`) && r.url().includes('status=DRAFT') && r.ok(),
          { timeout: 10000 },
        ),
        fillField(page, main(page), statusFilterField, 'Draft'),
      ]);
      if (!draftResp) throw new Error('selecting Draft did not query ?status=DRAFT');
      await page.getByRole('button', { name: 'Clear', exact: true }).waitFor({ state: 'visible' });
      await waitUntil(
        async () => (await page.locator('tr.table-row td:nth-child(3)').allInnerTexts()).map(squash),
        (statuses) => statuses.length > 0 && statuses.every((s) => s === 'Draft'),
        { describe: (s) => `Draft filter showed non-Draft statuses: ${s.join(', ')}` },
      );

      const [activeResp] = await Promise.all([
        page.waitForResponse(
          (r) => r.url().includes(`${API}?`) && r.url().includes('status=ACTIVE') && r.ok(),
          { timeout: 10000 },
        ),
        fillField(page, main(page), statusFilterField, 'Active'),
      ]);
      if (!activeResp) throw new Error('selecting Active did not query ?status=ACTIVE');
      await waitUntil(
        async () => {
          const empty = await page.getByText('No matching rule sets', { exact: true }).isVisible().catch(() => false);
          if (empty) return { ok: true };
          const statuses = (await page.locator('tr.table-row td:nth-child(3)').allInnerTexts()).map(squash);
          const names = await dataRowNames(page);
          return {
            ok: statuses.length > 0 && statuses.every((s) => s === 'Active') && !names.includes(setA.name),
            statuses,
          };
        },
        (res) => res.ok,
        { describe: (res) => `Active filter did not isolate Active rows: ${JSON.stringify(res)}` },
      );

      const [clearResp] = await Promise.all([
        page.waitForResponse(
          (r) => r.url().includes(`${API}?`) && !r.url().includes('status=') && r.ok(),
          { timeout: 10000 },
        ),
        page.getByRole('button', { name: 'Clear', exact: true }).click(),
      ]);
      if (!clearResp) throw new Error('Clear did not reload unfiltered rule sets');
      await waitUntil(
        () => page.getByRole('button', { name: 'Clear', exact: true }).count(),
        (n) => n === 0,
        { describe: () => 'Clear button stayed visible after clearing status filter' },
      );
      const resetValue = await readField(main(page), statusFilterField);
      if (resetValue !== 'All statuses') throw new Error(`status filter reads "${resetValue}" after Clear`);
      return `${STATUS_OPTIONS.length} status options verified; Draft -> Active -> Clear OK`;
    });

    await runCheck(ctx, 'rule-sets.list.sort-headers', async () => {
      await openSetsList(page);
      await waitUntil(() => dataRowNames(page), (names) => names.length >= 2, {
        describe: (n) => `need >= 2 rows on unfiltered page 0, saw: ${n.join(', ')}`,
      });
      const before = await dataRowNames(page);
      const sortRequests = [];
      const onRequest = (req) => {
        if (req.url().includes(`${API}?`)) sortRequests.push(new URL(req.url()).search);
      };
      page.on('request', onRequest);

      const nameHeader = page.getByRole('columnheader', { name: 'Name', exact: true });
      const arrows = [];
      const afterOrders = [];
      try {
        for (const expectedSort of ['ascending', 'descending']) {
          const responded = page
            .waitForResponse((r) => r.url().includes(`${API}?`) && r.request().method() === 'GET' && r.ok(), { timeout: 1200 })
            .catch(() => null);
          await nameHeader.click();
          await responded;
          const aria = await waitUntil(
            () => nameHeader.getAttribute('aria-sort'),
            (v) => v === expectedSort,
            { timeoutMs: 2000, describe: (v) => `Name header aria-sort stayed "${v}", expected "${expectedSort}"` },
          );
          arrows.push(aria);
          afterOrders.push(await dataRowNames(page));
        }
      } finally {
        page.off('request', onRequest);
      }

      const evaluation = evaluateRuleSetSortHeader({ before, afterOrders, arrows, sortRequests });
      return evaluation.detail;
    });

    // ── UI create + persistence ───────────────────────────────────────────────────────────────
    const created = { id: null, name: uniqueName(runId, 'ruleset-ui') };

    await runSteps(ctx, [
      {
        id: 'rule-sets.crud.create',
        run: async () => {
          const scope = await openForm(ctx, listSpec, createForm);
          await fillField(page, scope, field(createForm, 'Name'), `  ${created.name}  `);
          await fillField(page, scope, field(createForm, 'Description'), 'Created by rule-sets UAT');
          await fillField(page, scope, field(createForm, 'Engine type'), 'DROOLS');
          await scope.getByLabel('Effective date', { exact: true }).fill('2099-01-01');
          await scope.getByLabel('Expiration date', { exact: true }).fill('2099-06-30');
          await scope.getByRole('button', { name: 'Create', exact: true }).click();
          await page.waitForURL(/\/rule-sets\/(\d+)$/, { timeout: 15000 });
          created.id = page.url().match(/\/rule-sets\/(\d+)$/)[1];
          api.track('ruleSet', created.id, `${API}/${created.id}`);
          await page.getByRole('heading', { level: 1 }).filter({ hasText: created.name }).waitFor({ state: 'visible' });
          return `${created.name} -> id ${created.id}`;
        },
      },
      {
        id: 'rule-sets.crud.persist.create',
        run: async () => {
          const dto = await api.get(`${API}/${created.id}`);
          const expected = {
            name: created.name,
            description: 'Created by rule-sets UAT',
            engineType: 'DROOLS',
            status: 'DRAFT',
            effectiveDate: '2099-01-01',
            expirationDate: '2099-06-30',
          };
          const wrong = Object.entries(expected)
            .filter(([k, v]) => dto[k] !== v)
            .map(([k, v]) => `${k}: expected ${v}, API holds ${dto[k]}`);
          if (wrong.length) throw new Error(wrong.join('; '));
          return `${Object.keys(expected).length} fields verified via API`;
        },
      },
    ]);

    // ── detail page + rule CRUD, invalid DRL rejection, impact dialog, delete ────────────────
    const subject = created.id ? { id: Number(created.id), name: created.name } : setA;
    const detailSpec = buildRuleSetDetailSpec(detailFor(subject.id));
    const ruleForm = detailSpec.forms[0];
    const ruleDialog = (title) => scopeLocator(page, { kind: 'dialog', title });
    const rulesOf = async (ruleSetId) => (await api.get(`${RULES_API}/by-rule-set/${ruleSetId}?page=0&size=50`))?.content ?? [];
    const ruleRow = (ruleName) => page.locator('.rules-table tbody tr').filter({ hasText: ruleName }).first();

    await runCheck(ctx, 'rule-sets.detail.rules.empty-state', async () => {
      await openDetail(page, subject.id, subject.name);
      await page.getByText('No rules', { exact: true }).waitFor({ state: 'visible' });
      const statusText = squash(await detailValue(page, 'Status').innerText());
      if (statusText !== 'Draft') throw new Error(`detail Status reads "${statusText}", expected "Draft"`);
      return 'empty state "No rules" rendered on Draft rule set';
    });

    await runFieldContract(ctx, detailSpec, ruleForm);

    await runCheck(ctx, 'rule-sets.detail.field.Priority.required-when-cleared', async () => {
      const scope = await openForm(ctx, detailSpec, ruleForm);
      try {
        await fillField(page, scope, field(ruleForm, 'Name'), 'UAT priority probe');
        await fillField(page, scope, field(ruleForm, 'DRL content'), buildValidDrl('UAT priority probe'));
        await fillField(page, scope, field(ruleForm, 'Priority (100–1000)'), '');
        await blurField(page, scope, field(ruleForm, 'Priority (100–1000)'));
        const shown = await fieldError(scope, field(ruleForm, 'Priority (100–1000)'));
        if (shown !== 'Priority is required') {
          throw new Error(`mat-error is ${shown === null ? 'absent' : `"${shown}"`}, expected "Priority is required"`);
        }
        if (await scope.getByRole('button', { name: 'Create', exact: true }).isEnabled()) {
          throw new Error('Create stayed enabled after clearing Priority');
        }
        return `"${shown}"`;
      } finally {
        await scope.getByRole('button', { name: 'Cancel', exact: true }).click().catch(() => {});
        await scope.waitFor({ state: 'hidden', timeout: 3000 }).catch(() => {});
      }
    });

    const ruleState = {
      id: null,
      name: uniqueName(runId, 'rule-valid'),
      editedName: uniqueName(runId, 'rule-edited'),
      brokenName: uniqueName(runId, 'rule-invalid-drl'),
    };

    await runSteps(ctx, [
      {
        id: 'rule-sets.rules.invalid-drl-rejected',
        run: async () => {
          await openDetail(page, subject.id, subject.name);
          await page.locator('.add-rule-btn').click();
          const scope = ruleDialog('New rule');
          await scope.waitFor({ state: 'visible' });
          await fillField(page, scope, field(ruleForm, 'Name'), ruleState.brokenName);
          await fillField(page, scope, field(ruleForm, 'Priority (100–1000)'), '150');
          await fillField(page, scope, field(ruleForm, 'DRL content'), INVALID_DRL);
          await scope.getByRole('button', { name: 'Create', exact: true }).click();

          await banner(scope).waitFor({ state: 'visible', timeout: 10000 });
          const errorText = squash(await banner(scope).innerText()).replace(/^error_outline\s*/, '');
          if (!/INVALID_DRL_SYNTAX|compile|drl|syntax/i.test(errorText)) {
            throw new Error(`unexpected DRL compiler error banner: "${errorText}"`);
          }
          if (!(await scope.isVisible())) {
            throw new Error('New rule dialog closed despite invalid DRL');
          }
          await dismissSnackbars(page);
          await scope.getByRole('button', { name: 'Cancel', exact: true }).click();
          await scope.waitFor({ state: 'hidden' });

          const saved = await rulesOf(subject.id);
          if (saved.some((r) => r.name === ruleState.brokenName)) {
            throw new Error(`invalid DRL rule "${ruleState.brokenName}" was persisted in API`);
          }
          return errorText.slice(0, 140);
        },
      },
      {
        id: 'rule-sets.rules.create-valid',
        run: async () => {
          await openDetail(page, subject.id, subject.name);
          await page.locator('.add-rule-btn').click();
          const scope = ruleDialog('New rule');
          await scope.waitFor({ state: 'visible' });
          await fillField(page, scope, field(ruleForm, 'Name'), ruleState.name);
          await fillField(page, scope, field(ruleForm, 'Description'), 'Valid UAT DRL rule');
          await fillField(page, scope, field(ruleForm, 'Rule type'), 'Approval');
          await fillField(page, scope, field(ruleForm, 'Priority (100–1000)'), '150');
          await fillField(page, scope, field(ruleForm, 'DRL content'), buildValidDrl(ruleState.name));
          await scope.getByRole('button', { name: 'Create', exact: true }).click();
          await scope.waitFor({ state: 'hidden', timeout: 15000 });

          await ruleRow(ruleState.name).waitFor({ state: 'visible' });
          const rowText = squash(await ruleRow(ruleState.name).innerText());
          for (const token of [ruleState.name, 'APPROVAL', '150']) {
            if (!rowText.includes(token)) throw new Error(`rule row "${rowText}" missing "${token}"`);
          }
          const saved = (await rulesOf(subject.id)).find((r) => r.name === ruleState.name);
          if (!saved) throw new Error('created rule is visible in UI but missing from API');
          if (saved.ruleType !== 'APPROVAL' || Number(saved.priority) !== 150) {
            throw new Error(`API holds ruleType=${saved.ruleType}, priority=${saved.priority}`);
          }
          ruleState.id = saved.id;
          return `${ruleState.name} -> id ${ruleState.id}`;
        },
      },
    ]);

    // Now that the rule set has a rule row, run the full detail shell check (including .rules-table columns).
    if (ruleState.id) {
      await runShell(ctx, detailSpec, { heading: subject.name });
    }

    await runSteps(ctx, [
      {
        id: 'rule-sets.rules.edit',
        run: async () => {
          if (!ruleState.id) throw new Error('no created rule to edit');
          await openDetail(page, subject.id, subject.name);
          await ruleRow(ruleState.name).locator('.row-edit-btn').click();
          const scope = ruleDialog('Edit rule');
          await scope.waitFor({ state: 'visible' });

          const prefilledName = await readField(scope, field(ruleForm, 'Name'));
          if (prefilledName !== ruleState.name) {
            throw new Error(`Edit dialog Name prefilled "${prefilledName}", expected "${ruleState.name}"`);
          }
          await fillField(page, scope, field(ruleForm, 'Name'), ruleState.editedName);
          await fillField(page, scope, field(ruleForm, 'Rule type'), 'Risk');
          await fillField(page, scope, field(ruleForm, 'Priority (100–1000)'), '250');
          await fillField(page, scope, field(ruleForm, 'DRL content'), buildValidDrl(ruleState.editedName));
          await scope.getByRole('button', { name: 'Save', exact: true }).click();
          await scope.waitFor({ state: 'hidden', timeout: 15000 });

          await ruleRow(ruleState.editedName).waitFor({ state: 'visible' });
          await waitUntil(
            async () => squash(await ruleRow(ruleState.editedName).innerText()),
            (text) => text.includes('RISK') && text.includes('250'),
            { describe: (text) => `edited row reads "${text}"` },
          );
          const updated = await api.get(`${RULES_API}/${ruleState.id}`);
          if (updated.name !== ruleState.editedName || updated.ruleType !== 'RISK' || Number(updated.priority) !== 250) {
            throw new Error(`API after edit holds ${updated.name} / ${updated.ruleType} / ${updated.priority}`);
          }
          return `${ruleState.editedName} (RISK, priority 250)`;
        },
      },
      {
        id: 'rule-sets.rules.impact',
        run: async () => {
          if (!ruleState.id) throw new Error('no created rule to inspect impact');
          await openDetail(page, subject.id, subject.name);
          await ruleRow(ruleState.editedName).locator('.row-impact-btn').click();
          const dialog = scopeLocator(page, { kind: 'dialog', title: 'Rule impact' });
          await dialog.waitFor({ state: 'visible' });
          await dialog.getByTestId('rule-impact-fields').waitFor({ state: 'visible', timeout: 10000 });

          const renderedLabels = (await dialog.locator('.info-item .label').allInnerTexts()).map(squash);
          const missing = missingImpactLabels(renderedLabels);
          if (missing.length) {
            throw new Error(`Rule impact dialog missing labels: ${missing.join(', ')} (saw: ${renderedLabels.join(', ')})`);
          }
          const bodyText = squash(await dialog.getByTestId('rule-impact-fields').innerText());
          for (const expected of [String(ruleState.id), ruleState.editedName, String(subject.id)]) {
            if (!bodyText.includes(expected)) {
              throw new Error(`Rule impact body missing "${expected}"`);
            }
          }
          await dialog.locator('.close-btn').click();
          await dialog.waitFor({ state: 'hidden' });
          return `${RULE_IMPACT_LABELS.length} impact labels verified for rule ${ruleState.id}`;
        },
      },
      {
        id: 'rule-sets.rules.delete',
        run: async () => {
          if (!ruleState.id) throw new Error('no created rule to delete');
          await openDetail(page, subject.id, subject.name);
          await ruleRow(ruleState.editedName).locator('.row-delete-btn').click();
          await confirmMatDialog(page, {
            title: deleteRuleAction.confirm.title,
            message: deleteRuleAction.confirm.message,
            click: 'Cancel',
          });
          if (!(await rulesOf(subject.id)).some((r) => r.id === ruleState.id)) {
            throw new Error('Cancel deleted the rule');
          }

          await ruleRow(ruleState.editedName).locator('.row-delete-btn').click();
          await confirmMatDialog(page, {
            title: deleteRuleAction.confirm.title,
            message: deleteRuleAction.confirm.message,
            click: 'Delete',
          });
          await ruleRow(ruleState.editedName).waitFor({ state: 'hidden' });
          const proof = await expectGone(api, `${RULES_API}/${ruleState.id}`);
          return proof;
        },
      },
    ]);

    // ── lifecycle workflow on a dedicated fixture: DRAFT -> ACTIVE -> DEPRECATED ─────────────
    // Wrapped in try/finally so any ACTIVE UAT rule set is ALWAYS deprecated before teardown.
    const lifecycleSet = await ensure(ctx, 'ruleSet', { name: uniqueName(runId, 'lifecycle-rs') });
    await api.post(RULES_API, {
      ruleSetId: lifecycleSet.id,
      name: uniqueName(runId, 'lifecycle-rule'),
      ruleType: 'PRICING',
      priority: 200,
      content: buildValidDrl(uniqueName(runId, 'lifecycle-drl')),
    });

    const activateSpec = lifecycleActions.find((a) => a.name === 'Activate');
    const deprecateSpec = lifecycleActions.find((a) => a.name === 'Deprecate');
    const lifecycleState = { activated: false };

    try {
      await runSteps(ctx, [
        {
          id: 'rule-sets.lifecycle.activate.cancel-keeps-draft',
          run: async () => {
            await openDetail(page, lifecycleSet.id, lifecycleSet.name);
            await page.locator('.activate-btn').waitFor({ state: 'visible' });
            if (await page.locator('.deprecate-btn').count()) {
              throw new Error('Deprecate button should not be visible for a DRAFT rule set');
            }
            await page.getByTestId('activate-scope-note').waitFor({ state: 'visible' });
            await page.locator('.activate-btn').click();
            await confirmMatDialog(page, {
              title: activateSpec.confirm.title,
              message: activateSpec.confirm.message,
              click: 'Cancel',
            });
            const dto = await api.get(`${API}/${lifecycleSet.id}`);
            if (dto.status !== 'DRAFT') throw new Error(`Cancel changed status to ${dto.status}`);
            return 'Cancel kept status DRAFT';
          },
        },
        {
          id: 'rule-sets.lifecycle.activate',
          run: async () => {
            await openDetail(page, lifecycleSet.id, lifecycleSet.name);
            await page.locator('.activate-btn').click();
            const [activateResp] = await Promise.all([
              page.waitForResponse(
                (r) =>
                  r.url().includes(`${API}/${lifecycleSet.id}/activate`) &&
                  r.request().method() === 'POST',
                { timeout: 10000 },
              ),
              confirmMatDialog(page, {
                title: activateSpec.confirm.title,
                message: activateSpec.confirm.message,
                click: 'Activate',
              }),
            ]);
            const bodyText = await activateResp.text().catch(() => '');
            const classified = classifyActivationResult({
              status: activateResp.status(),
              bodyText,
            });

            if (classified.outcome === 'activated') {
              lifecycleState.activated = true;
              await waitUntil(
                async () => squash(await detailValue(page, 'Status').innerText()),
                (v) => v === 'Active',
                { describe: (v) => `Status stayed "${v}" after Activate` },
              );
              await page.locator('.deprecate-btn').waitFor({ state: 'visible' });
              const dto = await api.get(`${API}/${lifecycleSet.id}`);
              if (dto.status !== 'ACTIVE') throw new Error(`API status is ${dto.status}, expected ACTIVE`);
              return 'DRAFT -> ACTIVE via Activate dialog';
            }

            if (classified.outcome === 'inert-refused') {
              await banner(main(page)).waitFor({ state: 'visible', timeout: 5000 });
              const errText = squash(await banner(main(page)).innerText()).replace(/^error_outline\s*/, '');
              if (!/INERT_RULE_SET/i.test(errText)) {
                throw new Error(`expected INERT_RULE_SET in error banner, saw "${errText}"`);
              }
              await dismissSnackbars(page);
              const dto = await api.get(`${API}/${lifecycleSet.id}`);
              if (dto.status !== 'DRAFT') throw new Error(`inert refusal changed status to ${dto.status}`);
              return 'HTTP 422 [INERT_RULE_SET] surfaced cleanly (rules created via API start DRAFT with no rule-activate endpoint)';
            }

            throw new Error(`unexpected activate response: ${classified.detail}`);
          },
        },
        {
          id: 'rule-sets.lifecycle.deprecate',
          run: async () => {
            if (!lifecycleState.activated) {
              throw gap(
                'Cannot test ACTIVE -> DEPRECATED on a newly created rule set: POST /api/v1/rules creates DRAFT rules, no API/UI action promotes a rule to ACTIVE, and POST /api/v1/rule-sets/:id/activate rejects inert sets with HTTP 422 [INERT_RULE_SET]',
              );
            }
            await page.locator('.deprecate-btn').click();
            await confirmMatDialog(page, {
              title: deprecateSpec.confirm.title,
              message: deprecateSpec.confirm.message,
              click: 'Cancel',
            });
            if ((await api.get(`${API}/${lifecycleSet.id}`)).status !== 'ACTIVE') {
              throw new Error('Cancel changed ACTIVE status');
            }

            await page.locator('.deprecate-btn').click();
            await confirmMatDialog(page, {
              title: deprecateSpec.confirm.title,
              message: deprecateSpec.confirm.message,
              click: 'Deprecate',
            });
            await waitUntil(
              async () => squash(await detailValue(page, 'Status').innerText()),
              (v) => v === 'Deprecated',
              { describe: (v) => `Status stayed "${v}" after Deprecate` },
            );
            await waitUntil(
              () => page.locator('.deprecate-btn').count(),
              (n) => n === 0,
              { describe: () => 'Deprecate button stayed visible after deprecation' },
            );
            const dto = await api.get(`${API}/${lifecycleSet.id}`);
            if (dto.status !== 'DEPRECATED') throw new Error(`API status is ${dto.status}, expected DEPRECATED`);
            return 'ACTIVE -> DEPRECATED via Deprecate dialog';
          },
        },
      ]);
    } finally {
      // Safety net: never leave an ACTIVE UAT rule set behind (it cannot be deleted and could affect pricing).
      try {
        const current = await api.get(`${API}/${lifecycleSet.id}`);
        if (current?.status === 'ACTIVE') {
          await api.post(`${API}/${lifecycleSet.id}/deprecate`, {});
        }
      } catch {
        /* best-effort cleanup before api.teardown() */
      }
    }

    // Touch setZ in a read-only sanity check so fixture creation is explicitly accounted for.
    await runCheck(ctx, 'rule-sets.detail.not-found', async () => {
      await goto(page, '/rule-sets/999999999');
      await page.getByText('Rule set not found', { exact: true }).waitFor({ state: 'visible' });
      await dismissSnackbars(page);
      await page.getByRole('button', { name: 'Back to rule sets', exact: true }).click();
      await page.waitForURL((url) => url.pathname === listSpec.path);
      return `not-found empty state -> Back to rule sets (${setZ.id} tracked)`;
    });
  },
};
