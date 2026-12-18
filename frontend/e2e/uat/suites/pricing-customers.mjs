/**
 * Pricing customers suite: list shell, New pricing customer dialog field contract,
 * dialog create, detail card verification, inline edit (preserving externalId) + reload
 * persistence, soft delete + API 404 check, and seeded-DB-safe unfiltered sort-header check.
 */
import { goto } from '../../lib/browser.mjs';
import { runCheck, runSteps, defect, waitUntil } from '../../lib/health.mjs';
import { scopeLocator, fillField } from '../../lib/fields.mjs';
import { confirmMatDialog } from '../../lib/dialogs.mjs';
import { ensure, uniqueName } from '../fixtures.mjs';
import { squash, expectGone } from '../lib/suite-helpers.mjs';
import { list, detail, editForm } from '../specs/pricing-customers.mjs';
import { runShell } from '../runners/shell.mjs';
import { runFieldContract, openForm } from '../runners/fieldContract.mjs';

const API = '/api/v1/pricing-customers';
const field = (form, label) => form.fields.find((f) => f.label === label);

const dataRowNames = async (page) =>
  (await page.locator('tr.table-row td:nth-child(1)').allInnerTexts()).map(squash);

/**
 * Pure validator confirming created/edited pricing customer fields persisted in the API
 * response and that `externalId` remained unchanged across inline edits.
 */
export function verifyPricingCustomerPersistence(actual, expected) {
  const diffs = [];
  if (actual?.externalId !== expected.externalId) {
    diffs.push(`externalId="${actual?.externalId}" (expected "${expected.externalId}")`);
  }
  if (actual?.name !== expected.name) {
    diffs.push(`name="${actual?.name}" (expected "${expected.name}")`);
  }
  if ((actual?.type ?? '') !== (expected.type ?? '')) {
    diffs.push(`type="${actual?.type}" (expected "${expected.type}")`);
  }
  if ((actual?.industry ?? '') !== (expected.industry ?? '')) {
    diffs.push(`industry="${actual?.industry}" (expected "${expected.industry}")`);
  }
  if ((actual?.segment ?? '') !== (expected.segment ?? '')) {
    diffs.push(`segment="${actual?.segment}" (expected "${expected.segment}")`);
  }
  if ((actual?.region ?? '') !== (expected.region ?? '')) {
    diffs.push(`region="${actual?.region}" (expected "${expected.region}")`);
  }
  if (expected.churnScore !== undefined && Number(actual?.churnScore) !== Number(expected.churnScore)) {
    diffs.push(`churnScore=${actual?.churnScore} (expected ${expected.churnScore})`);
  }
  if (expected.annualRevenue !== undefined && Number(actual?.annualRevenue) !== Number(expected.annualRevenue)) {
    diffs.push(`annualRevenue=${actual?.annualRevenue} (expected ${expected.annualRevenue})`);
  }
  if (diffs.length) {
    throw new Error(`pricing customer persistence mismatch: ${diffs.join('; ')}`);
  }
  return `externalId=${actual.externalId}, name="${actual.name}", segment=${actual.segment}, region=${actual.region}`;
}

/**
 * Unfiltered sort-header check (seeded-DB safe — never filters out DEMO-* rows).
 * Clicks the "Name" column header twice and verifies either visible rows reorder or
 * server sort requests (`sort=name,...`) are sent; otherwise throws a Defect.
 */
export async function verifySortHeaders(page, { apiPath = API, responseTimeoutMs = 1000 } = {}) {
  await waitUntil(() => dataRowNames(page), (names) => names.length >= 2, {
    describe: (n) => `need >= 2 rows on page 0 to test sorting, saw: ${n.join(', ')}`,
  });
  const before = await dataRowNames(page);
  const sortRequests = [];
  const onRequest = (request) => {
    if (request.url().includes(`${apiPath}?`)) {
      sortRequests.push(new URL(request.url()).search);
    }
  };
  page.on('request', onRequest);
  const header = page.getByRole('columnheader', { name: 'Name', exact: true });
  const orders = [];
  const arrows = [];
  try {
    for (let click = 0; click < 2; click++) {
      const responded = page.waitForResponse(
        (r) => r.url().includes(`${apiPath}?`) && r.request().method() === 'GET' && r.ok(),
        { timeout: responseTimeoutMs },
      ).catch(() => null);
      await header.click();
      await responded;
      arrows.push(await header.getAttribute('aria-sort'));
      orders.push(await dataRowNames(page));
    }
  } finally {
    page.off('request', onRequest);
  }
  const reordered = orders.some((o) => JSON.stringify(o) !== JSON.stringify(before));
  const hasNameSort = sortRequests.some((qs) => /[?&]sort=name(?:%2C|,)/i.test(qs));
  if (!reordered && !hasNameSort) {
    throw defect(
      `clicking "Name" twice set aria-sort to ${arrows.join(' then ')} but sent no sort request and left ${before.length} rows in the same order`,
    );
  }
  return reordered
    ? `rows reordered (aria-sort ${arrows.join(', ')})`
    : `requests: ${sortRequests.join(' ')}`;
}

async function detailValue(page, label) {
  const escaped = label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const item = page.locator('.info-item').filter({
    has: page.locator('.label', { hasText: new RegExp(`^${escaped}$`, 'i') }),
  }).first();
  await item.waitFor({ state: 'visible' });
  return squash(await item.locator('.value').innerText());
}

async function openDetail(page, id, expectedHeading) {
  const loaded = page.waitForResponse(
    (r) => r.request().method() === 'GET' && new URL(r.url()).pathname === `${API}/${id}` && r.ok(),
    { timeout: 15000 },
  ).catch(() => null);
  await goto(page, `/pricing-customers/${id}`);
  await loaded;
  const h1 = page.getByRole('heading', { level: 1 }).first();
  await h1.waitFor({ state: 'visible' });
  if (expectedHeading) {
    await waitUntil(async () => squash(await h1.innerText()), (text) => text === expectedHeading, {
      describe: (text) => `detail heading is "${text}", expected "${expectedHeading}"`,
    });
  }
}

export default {
  id: 'pricing-customers',
  backend: 'pricing',

  async run(ctx) {
    const { page, api, runId } = ctx;
    const createForm = list.forms[0];

    // Ensure at least two run-isolated fixtures exist so list & sort checks work even on an empty DB.
    await ensure(ctx, 'pricingCustomer', { name: uniqueName(runId, 'AAA-cust'), segment: 'SMB', region: 'NA' });
    await ensure(ctx, 'pricingCustomer', { name: uniqueName(runId, 'ZZZ-cust'), segment: 'ENTERPRISE', region: 'EMEA' });

    await runShell(ctx, list);
    await runFieldContract(ctx, list, createForm);

    await runCheck(ctx, 'pricing-customers.list.sort-headers', async () => {
      const listed = page.waitForResponse(
        (r) => r.request().method() === 'GET' && r.url().includes(`${API}?`) && r.ok(),
        { timeout: 15000 },
      ).catch(() => null);
      await goto(page, list.path);
      await listed;
      return verifySortHeaders(page);
    }, { hypothesis: 'H-CPQ-PR-006' });

    const state = {
      id: null,
      externalId: uniqueName(runId, 'cust-ext'),
      name: uniqueName(runId, 'cust'),
      updatedName: uniqueName(runId, 'cust-edited'),
    };

    await runSteps(ctx, [
      {
        id: 'pricing-customers.crud.create',
        run: async () => {
          const scope = await openForm(ctx, list, createForm);
          await fillField(page, scope, field(createForm, 'External ID'), `  ${state.externalId}  `);
          await fillField(page, scope, field(createForm, 'Name'), `  ${state.name}  `);
          await fillField(page, scope, field(createForm, 'Type'), 'ACCOUNT');
          await fillField(page, scope, field(createForm, 'Industry'), 'Technology');
          await fillField(page, scope, field(createForm, 'Segment'), 'SMB');
          await fillField(page, scope, field(createForm, 'Region'), 'EMEA');
          await fillField(page, scope, field(createForm, 'Churn score'), '25');
          await fillField(page, scope, field(createForm, 'Annual revenue'), '125000');

          const createdResp = page.waitForResponse(
            (r) => r.request().method() === 'POST' && new URL(r.url()).pathname === API && r.ok(),
            { timeout: 15000 },
          );
          await scope.getByRole('button', { name: 'Create', exact: true }).click();
          await createdResp;
          await page.waitForURL(/\/pricing-customers\/(\d+)$/, { timeout: 15000 });
          state.id = page.url().match(/\/pricing-customers\/(\d+)$/)[1];
          api.track('pricingCustomer', state.id, `${API}/${state.id}`);

          const stored = await api.get(`${API}/${state.id}`);
          return verifyPricingCustomerPersistence(stored, {
            externalId: state.externalId,
            name: state.name,
            type: 'ACCOUNT',
            industry: 'Technology',
            segment: 'SMB',
            region: 'EMEA',
            churnScore: 25,
            annualRevenue: 125000,
          });
        },
      },
      {
        id: 'pricing-customers.crud.detail-card',
        run: async () => {
          const detailPath = `/pricing-customers/${state.id}`;
          await runShell(ctx, detail, { path: detailPath, heading: state.name });
          await openDetail(page, state.id, state.name);

          const checks = [
            ['External ID', state.externalId],
            ['Type', 'ACCOUNT'],
            ['Segment', 'SMB'],
            ['Region', 'EMEA'],
            ['Industry', 'Technology'],
            ['Churn score', '25'],
            ['Annual revenue', '125000'],
          ];
          for (const [label, expected] of checks) {
            const actual = await detailValue(page, label);
            if (actual !== expected) {
              throw new Error(`detail card "${label}" shows "${actual}", expected "${expected}"`);
            }
          }
          return `verified ${checks.length} detail card fields`;
        },
      },
      {
        id: 'pricing-customers.crud.inline-edit-persists',
        run: async () => {
          await openDetail(page, state.id, state.name);
          await page.getByRole('button', { name: 'Edit', exact: true }).click();

          const card = scopeLocator(page, editForm.scope);
          await card.waitFor({ state: 'visible' });

          // External ID is deliberately excluded from the inline edit form.
          const extIdInputs = await card.getByRole('textbox', { name: 'External ID', exact: true }).count();
          if (extIdInputs > 0) {
            throw new Error('inline edit form unexpectedly rendered an External ID input');
          }

          await fillField(page, card, field(editForm, 'Name'), state.updatedName);
          await fillField(page, card, field(editForm, 'Type'), 'PARTNER');
          await fillField(page, card, field(editForm, 'Industry'), 'Finance');
          await fillField(page, card, field(editForm, 'Segment'), 'Enterprise');
          await fillField(page, card, field(editForm, 'Region'), 'APAC');
          await fillField(page, card, field(editForm, 'Churn score'), '40');
          await fillField(page, card, field(editForm, 'Annual revenue'), '250000');

          // Save button lives in the page header outside the mat-card.
          const savedResp = page.waitForResponse(
            (r) => r.request().method() === 'PUT' && new URL(r.url()).pathname === `${API}/${state.id}` && r.ok(),
            { timeout: 15000 },
          );
          await page.getByRole('button', { name: 'Save', exact: true }).click();
          await savedResp;
          await scopeLocator(page, { kind: 'card', title: 'Pricing customer details' }).waitFor({ state: 'visible' });

          // Reload from scratch and verify UI + API persistence with unchanged externalId.
          await openDetail(page, state.id, state.updatedName);
          const uiChecks = [
            ['External ID', state.externalId],
            ['Type', 'PARTNER'],
            ['Segment', 'Enterprise'],
            ['Region', 'APAC'],
            ['Industry', 'Finance'],
            ['Churn score', '40'],
            ['Annual revenue', '250000'],
          ];
          for (const [label, expected] of uiChecks) {
            const actual = await detailValue(page, label);
            if (actual !== expected) {
              throw new Error(`reloaded detail card "${label}" shows "${actual}", expected "${expected}"`);
            }
          }

          const stored = await api.get(`${API}/${state.id}`);
          state.name = state.updatedName;
          return verifyPricingCustomerPersistence(stored, {
            externalId: state.externalId,
            name: state.updatedName,
            type: 'PARTNER',
            industry: 'Finance',
            segment: 'ENTERPRISE',
            region: 'APAC',
            churnScore: 40,
            annualRevenue: 250000,
          });
        },
      },
      {
        id: 'pricing-customers.crud.delete',
        run: async () => {
          await openDetail(page, state.id, state.name);
          const deletedResp = page.waitForResponse(
            (r) => r.request().method() === 'DELETE' && new URL(r.url()).pathname === `${API}/${state.id}` && r.ok(),
            { timeout: 15000 },
          );
          await page.getByRole('button', { name: 'Delete', exact: true }).click();
          await confirmMatDialog(page, {
            title: 'Delete pricing customer',
            message: /Soft-delete ".+" \(.+\)\? It will be removed from the pricing customers list\./,
            click: 'Delete',
          });
          await deletedResp;
          await page.waitForURL((url) => url.pathname === list.path, { timeout: 15000 });
          return expectGone(api, `${API}/${state.id}`);
        },
      },
    ]);
  },
};
