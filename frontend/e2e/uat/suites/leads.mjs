/**
 * Leads suite: shell + field contract + CRUD from the spec, the lifecycle workflow, and
 * hand-written checks for status tabs, the priority filter, per-status row menus, the list's
 * Material confirmations, autocomplete pick/clear behaviour and the registered hypotheses.
 */
import { BASE, goto } from '../../lib/browser.mjs';
import { runCheck, defect, waitUntil } from '../../lib/health.mjs';
import { expectNoNativeDialog, confirmMatDialog, withNativeDialog } from '../../lib/dialogs.mjs';
import { settleOverlays, expectNoSnackbar, dismissSnackbars } from '../../lib/overlays.mjs';
import { scopeLocator, controlLocator, formFieldLocator, fillField, readField, selectOptions } from '../../lib/fields.mjs';
import { unwrap } from '../../lib/api.mjs';
import { ensure, uniqueName } from '../fixtures.mjs';
import { list, detail, STATUS_TABS, priorityFilter } from '../specs/leads.mjs';
import { runShell } from '../runners/shell.mjs';
import { runFieldContract } from '../runners/fieldContract.mjs';
import { runCrud } from '../runners/crud.mjs';
import { runLeadLifecycle, openLead, expectApiStatus } from '../workflows/lead-lifecycle.mjs';
import { squash, searchBox, findRow, isGone, openRowMenu } from '../lib/suite-helpers.mjs';

const API = '/api/v1/leads';
const DETAIL_URL = /\/leads\/(\d+)$/;

/** Search by the run-unique title (leads filters on `GET /api/v1/leads?q=…`, not `/search`) and return the row. */
async function findLeadRow(page, title) {
  const responded = page.waitForResponse((response) => {
    if (response.request().method() !== 'GET' || !response.ok()) return false;
    const url = new URL(response.url());
    return url.pathname === API && url.searchParams.get('q') === title;
  }, { timeout: 10000 });
  const [row] = await Promise.all([
    findRow(page, {
      path: list.path,
      searchPlaceholder: list.searchPlaceholder,
      query: title,
      exactBoundary: true,
    }),
    responded,
  ]);
  await row.waitFor({ state: 'visible', timeout: 10000 });
  return row;
}

/** Open the row menu of a lead and return the visible menu item labels. */
async function openLeadRowMenu(page, title) {
  const row = await findLeadRow(page, title);
  return openRowMenu(page, row, `Actions for ${title}`);
}

/** Drive a lead to a status through the API. A converted lead's deal is ledgered for teardown. */
async function leadIn(ctx, status, overrides = {}) {
  const lead = await ensure(ctx, 'lead', overrides);
  const step = (action, body = {}) => ctx.api.post(`${API}/${lead.id}/${action}`, body);
  if (status === 'NEW') return lead;
  if (status === 'LOST') return step('lose', { reason: 'UAT fixture' });
  await step('contact');
  if (status === 'CONTACTED') return ctx.api.get(`${API}/${lead.id}`);
  await step('qualify');
  if (status === 'QUALIFIED') return ctx.api.get(`${API}/${lead.id}`);
  const converted = await step('convert');
  if (converted?.convertedDealId != null) {
    ctx.api.track('deal', converted.convertedDealId, `/api/v1/deals/${converted.convertedDealId}`);
  }
  return converted;
}

export default {
  id: 'leads',
  backend: 'crm',

  async run(ctx) {
    const { page, api, runId } = ctx;
    const baseForm = list.forms[0];
    const field = (label) => baseForm.fields.find((f) => f.label === label);
    const formScope = () => scopeLocator(page, baseForm.scope);

    const org = await ensure(ctx, 'organization');
    const contact = await ensure(ctx, 'contact');
    const contactName = `${contact.firstName} ${contact.lastName}`;
    const form = {
      ...baseForm,
      fields: baseForm.fields.map((f) => (f.label === 'Organization' ? { ...f, sample: org.name } : f)),
    };

    await runShell(ctx, list);
    await runFieldContract(ctx, list, baseForm);

    await runCrud(ctx, list, form, {
      entity: 'lead',
      apiPath: API,
      nameField: 'Title',
      detailUrl: DETAIL_URL,
      editPath: (id) => `/leads/${id}/edit`,
      deleteAction: detail.actions.find((a) => a.name === 'Delete'),
    });

    // ── detail ────────────────────────────────────────────────────────────────
    const full = await ensure(ctx, 'lead', {
      contactId: contact.id, organizationId: org.id, description: 'Detail fixture description',
      source: 'Webinar', priority: 'HIGH', estimatedValue: 1500,
    });
    await runShell(ctx, detail, { path: `/leads/${full.id}`, heading: full.title });

    await runCheck(ctx, 'leads.detail.populated-cards', async () => {
      await openLead(page, full, 'NEW');
      const info = squash(await scopeLocator(page, { kind: 'card', title: 'Lead Information' }).innerText());
      for (const value of ['Webinar', '$1,500.00']) {
        if (!info.includes(value)) throw new Error(`Lead Information card does not show "${value}": ${info}`);
      }
      await scopeLocator(page, { kind: 'card', title: 'Description' }).getByText('Detail fixture description').waitFor({ state: 'visible' });
      await scopeLocator(page, { kind: 'card', title: 'Organization' }).getByRole('link', { name: org.name }).waitFor({ state: 'visible' });
      await scopeLocator(page, { kind: 'card', title: 'Contact' }).getByRole('link', { name: contactName }).click();
      await page.waitForURL((url) => url.pathname === `/contacts/${contact.id}`);
      return `contact link -> /contacts/${contact.id}`;
    });

    // UI-CRM-SLDS Phase 3: the agent panel is always rendered on the lead detail page (state is
    // 'empty' until Jev scores the lead, 'ready' once it has — never a silent absence), and its
    // collapse/expand toggle works.
    await runCheck(ctx, 'leads.detail.agent-panel-present-and-collapsible', async () => {
      await openLead(page, full, 'NEW');
      const panel = page.getByTestId('agent-panel');
      await panel.waitFor({ state: 'visible' });
      const toggle = panel.getByRole('button', { name: /Collapse agent panel|Expand agent panel/ });
      const before = (await toggle.getAttribute('aria-expanded')) === 'true';
      await toggle.click();
      await waitUntil(() => toggle.getAttribute('aria-expanded'), (v) => (v === 'true') !== before, {
        describe: (v) => `aria-expanded stayed "${v}" after clicking the collapse toggle`,
      });
      await toggle.click();
      await waitUntil(() => toggle.getAttribute('aria-expanded'), (v) => (v === 'true') === before, {
        describe: (v) => `aria-expanded is "${v}" after toggling twice, expected it restored to ${before}`,
      });
      return `collapse/expand toggles aria-expanded (started ${before})`;
    });

    const bare = await ensure(ctx, 'lead', { source: null, estimatedValue: null });
    await runCheck(ctx, 'leads.detail.empty-cards-hidden', async () => {
      await openLead(page, bare, 'NEW');
      for (const title of ['Contact', 'Organization', 'Description', 'Lost Reason']) {
        if (await scopeLocator(page, { kind: 'card', title }).isVisible()) {
          throw new Error(`"${title}" card is rendered for a lead that has none`);
        }
      }
      const info = squash(await scopeLocator(page, { kind: 'card', title: 'Lead Information' }).innerText());
      if (!/Source\s*—/i.test(info) || !/Estimated Value\s*—/i.test(info)) {
        throw new Error(`empty Source / Estimated Value should render "—": ${info}`);
      }
    });

    // H-CRM-020: the list shows a humanised badge ("New") while the detail chip prints the enum.
    await runCheck(ctx, 'leads.detail.status-chip-is-humanised', async () => {
      const row = await findLeadRow(page, full.title);
      const badge = (await row.getByRole('cell').nth(1).innerText()).trim();
      await openLead(page, full);
      // H-CRM-020 fix: the detail header uses the shared status badge, as the list does.
      const chip = (await page.locator('.detail-header app-status-badge').first().innerText()).trim();
      if (chip !== badge) throw defect(`list badge says "${badge}" but the detail chip says "${chip}"`);
      return `"${chip}" on both`;
    }, { hypothesis: 'H-CRM-020' });

    await runCheck(ctx, 'leads.detail.back-returns-to-list', async () => {
      await openLead(page, full);
      await page.getByRole('button', { name: 'Go back to leads', exact: true }).click();
      await page.waitForURL((url) => url.pathname === list.path);
    });

    await runCheck(ctx, 'leads.detail.delete-cancel-keeps-record', async () => {
      await openLead(page, bare);
      await withNativeDialog(page, { type: 'confirm', message: `Delete lead "${bare.title}"?`, accept: false },
        () => page.getByRole('button', { name: 'Delete', exact: true }).click());
      if (await isGone(api, `${API}/${bare.id}`)) throw new Error('record disappeared although the confirm was cancelled');
    });

    // The "Mark Lead as Lost" dialog as a form: label, placeholder, required error, gated submit.
    await runFieldContract(ctx, { ...detail, path: `/leads/${bare.id}` }, detail.forms[0]);

    // ── lifecycle workflow ────────────────────────────────────────────────────
    await runLeadLifecycle(ctx, detail);

    // H-CRM-017: a reason consisting entirely of whitespace must not advance the lead.
    await runCheck(ctx, 'leads.lost.whitespace-reason-rejected', async () => {
      const lead = await ensure(ctx, 'lead');
      const loseForm = detail.forms[0];
      await openLead(page, lead, 'NEW');
      await page.getByRole('button', { name: 'Mark Lost', exact: true }).click();
      const dialog = scopeLocator(page, loseForm.scope);
      await dialog.waitFor({ state: 'visible' });
      const reason = controlLocator(dialog, loseForm.fields[0]);
      await reason.fill('   ');
      await reason.press('Tab');
      const submit = dialog.getByRole('button', { name: loseForm.submit.name, exact: true });
      await submit.waitFor({ state: 'visible' });
      if (!(await submit.isEnabled())) {
        await dialog.getByRole('button', { name: 'Cancel', exact: true }).click();
        await dialog.waitFor({ state: 'hidden' });
        await expectApiStatus(api, lead.id, 'NEW');
        return 'whitespace-only reason keeps the submit button disabled and the lead stays NEW';
      }
      const responded = page.waitForResponse((r) => r.url().includes(`${API}/${lead.id}/lose`), { timeout: 8000 }).catch(() => null);
      await submit.click();
      const response = await responded;
      await dialog.waitFor({ state: 'hidden', timeout: 1000 }).catch(() => {});
      const dto = await api.get(`${API}/${lead.id}`);
      await dismissSnackbars(page);
      throw defect(`dialog accepts a whitespace-only reason; POST /lose answered ${response?.status() ?? 'nothing'}, lead is now ${dto.status} (lostReason=${JSON.stringify(dto.lostReason)})`);
    }, { hypothesis: 'H-CRM-017' });

    // ── list: search, tabs, filter ────────────────────────────────────────────
    await runCheck(ctx, 'leads.search.finds-by-title', async () => {
      const row = await findLeadRow(page, full.title);
      const text = squash(await row.innerText());
      for (const value of [full.title, 'New', 'High', 'Webinar', '$1,500.00', contactName, org.name]) {
        if (!text.includes(value)) throw new Error(`row does not show "${value}": ${text}`);
      }
      return text.slice(0, 120);
    });

    // UI-CRM-SLDS Phase 2: the list renders the shared DataTableComponent, not a raw mat-table.
    await runCheck(ctx, 'leads.list.uses-shared-data-table', async () => {
      await findLeadRow(page, full.title);
      await page.getByTestId('data-table').waitFor({ state: 'visible', timeout: 5000 });
    });

    await runCheck(ctx, 'leads.list.empty-cells-render-dash', async () => {
      const row = await findLeadRow(page, bare.title);
      const cells = (await row.getByRole('cell').allInnerTexts()).map((t) => t.trim());
      // Title, Status, Priority, Source, Estimated Value, Contact, Organization, actions
      for (const index of [3, 4, 5, 6]) {
        if (cells[index] !== '—') throw new Error(`cell ${index} renders "${cells[index]}", expected "—"`);
      }
    });

    await runCheck(ctx, 'leads.search.clear-restores-list', async () => {
      await findLeadRow(page, full.title);
      await page.getByRole('button', { name: 'Clear search', exact: true }).click();
      await waitUntil(() => searchBox(page, list.searchPlaceholder).inputValue(), (value) => value === '', {
        describe: (value) => `search box still holds "${value}" after Clear`,
      });
    });

    await runCheck(ctx, 'leads.row.click-opens-detail', async () => {
      const row = await findLeadRow(page, full.title);
      await row.getByRole('cell').nth(3).click();
      await page.waitForURL((url) => url.pathname === `/leads/${full.id}`);
    });

    await runCheck(ctx, 'leads.tabs.labels', async () => {
      await goto(page, list.path);
      await page.getByRole('tab').first().waitFor({ state: 'visible' });
      const labels = (await page.getByRole('tab').allInnerTexts()).map((t) => t.trim());
      const expected = STATUS_TABS.map((t) => t.label);
      if (JSON.stringify(labels) !== JSON.stringify(expected)) throw new Error(`tabs are [${labels}], expected [${expected}]`);
      return labels.join(' | ');
    });

    // One lead per reachable status so that every tab has something to show.
    const byStatus = {
      NEW: full,
      CONTACTED: await leadIn(ctx, 'CONTACTED'),
      QUALIFIED: await leadIn(ctx, 'QUALIFIED'),
      CONVERTED: await leadIn(ctx, 'CONVERTED'),
      LOST: await leadIn(ctx, 'LOST'),
    };

    for (const tab of STATUS_TABS.filter((t) => t.status)) {
      await runCheck(ctx, `leads.tabs.${tab.label}`, async () => {
        const listUrl = new URL(list.path, BASE);
        await page.goto(listUrl.href, { waitUntil: 'domcontentloaded' });
        const responded = page.waitForResponse((response) => {
          const url = new URL(response.url());
          return response.request().method() === 'GET' && url.origin === listUrl.origin &&
            url.pathname === API && url.searchParams.get('status') === tab.status;
        }, { timeout: 8000 }).catch(() => null);
        await page.getByRole('tab', { name: tab.label, exact: true }).click();
        const response = await responded;
        if (!response) throw new Error(`selecting the tab did not receive the status=${tab.status} response`);
        if (!response.ok()) throw new Error(`status=${tab.status} returned HTTP ${response.status()}`);
        const payload = unwrap(await response.json());
        const leads = payload?.content ?? payload;
        if (!Array.isArray(leads) || leads.some((lead) => lead.status !== tab.status)) {
          throw new Error(`status=${tab.status} returned an invalid or mixed lead page`);
        }
        const rows = page.getByTestId('data-table').locator('tr.mat-mdc-row:visible');
        if (!leads.length) {
          if (byStatus[tab.status]) throw new Error(`a ${tab.status} lead exists but the tab shows no rows`);
          await page.getByText('No matching leads', { exact: true }).waitFor({ state: 'visible' });
          if (await rows.count()) throw new Error(`tab "${tab.label}" still renders rows for an empty response`);
          return 'no leads in this status — "No matching leads" shown';
        }

        // Angular can still display the previous tab after the filtered HTTP response arrives.
        const expectedTitles = leads.map((lead) => lead.title).sort();
        const rendered = await waitUntil(
          () => rows.evaluateAll((items) => items.map((row) => ({
            title: row.cells[0]?.innerText.trim(),
            badge: row.cells[1]?.innerText.trim(),
          }))),
          (items) => items.every((row) => row.badge === tab.label) &&
            JSON.stringify(items.map((row) => row.title).sort()) === JSON.stringify(expectedTitles),
          {
            timeoutMs: 4000,
            describe: (items) => `tab "${tab.label}" did not render the ${leads.length} filtered rows with "${tab.label}" badges; visible statuses: ${[...new Set(items.map((row) => row.badge))].join(', ')}`,
          },
        );
        return `${rendered.length} row(s), all "${tab.label}"`;
      });
    }

    await runCheck(ctx, 'leads.filter.priority.options', async () => {
      await goto(page, list.path);
      const scope = scopeLocator(page, { kind: 'page' });
      const shown = await readField(scope, priorityFilter);
      if (shown !== priorityFilter.default) throw new Error(`filter shows "${shown}", expected "${priorityFilter.default}"`);
      const actual = await selectOptions(page, scope, priorityFilter);
      const expected = priorityFilter.options.map((o) => o.label);
      if (JSON.stringify(actual) !== JSON.stringify(expected)) throw new Error(`options are [${actual}], expected [${expected}]`);
      return actual.join(' | ');
    });

    await runCheck(ctx, 'leads.filter.priority.filters-rows', async () => {
      await goto(page, list.path);
      const scope = scopeLocator(page, { kind: 'page' });
      const requested = page.waitForRequest((r) => r.url().includes(`${API}?`) && r.url().includes('priority=HIGH'), { timeout: 8000 })
        .catch(() => null);
      await fillField(page, scope, priorityFilter, 'High');
      if (!(await requested)) throw new Error('choosing HIGH did not request priority=HIGH');
      await page.waitForLoadState('networkidle').catch(() => {});
      const rows = page.locator('tr.mat-mdc-row');
      await waitUntil(() => rows.count(), (n) => n > 0, { timeoutMs: 5000, describe: () => 'no rows although a HIGH lead exists' });
      const values = (await rows.locator('td:nth-child(3)').allInnerTexts()).map((t) => t.trim());
      const wrong = values.filter((v) => v !== 'High');
      if (wrong.length) throw new Error(`HIGH filter lists priorities ${[...new Set(wrong)].join(', ')}`);
      return `${values.length} row(s), all High`;
    });

    await runCheck(ctx, 'leads.list.page-sizes', async () => {
      await goto(page, list.path);
      await page.locator('mat-paginator mat-form-field').click();
      const options = (await page.getByRole('option').allInnerTexts()).map((t) => t.trim());
      await page.keyboard.press('Escape');
      await settleOverlays(page);
      const expected = list.tables[0].pageSizes.map(String);
      if (JSON.stringify(options) !== JSON.stringify(expected)) throw new Error(`page sizes are [${options}], expected [${expected}]`);
    });

    // ── list: row menus per status ────────────────────────────────────────────
    const menuFor = (status) => list.actions.filter((a) => a.in === 'menu' && a.visibleWhen.includes(status)).map((a) => a.name);

    for (const status of ['NEW', 'CONTACTED', 'QUALIFIED', 'LOST']) {
      await runCheck(ctx, `leads.row-menu.${status}`, async () => {
        const items = await openLeadRowMenu(page, byStatus[status].title);
        const path = new URL(page.url()).pathname;
        if (path !== list.path) throw new Error(`opening the row menu navigated to ${path}`);
        await page.keyboard.press('Escape');
        await settleOverlays(page);
        const expected = menuFor(status);
        if (JSON.stringify(items) !== JSON.stringify(expected)) throw new Error(`menu is [${items}], expected [${expected}]`);
        return items.join(' | ');
      });
    }

    // H-CRM-015: every item is conditional and none applies to CONVERTED. Before DRG-750 the
    // trigger stayed enabled and opened an empty panel; the DataTable now renders no trigger for
    // a row with no applicable actions, which also resolves the hypothesis.
    await runCheck(ctx, 'leads.row-menu.CONVERTED-is-not-empty', async () => {
      const { title } = byStatus.CONVERTED;
      const row = await findLeadRow(page, title);
      const trigger = row.getByRole('button', { name: `Actions for ${title}`, exact: true });
      if (!(await trigger.count())) {
        return 'no row-menu trigger: no action applies to a CONVERTED lead';
      }
      await trigger.click();
      const menu = page.getByRole('menu');
      await menu.waitFor({ state: 'visible' });
      const items = (await menu.getByRole('menuitem').allInnerTexts()).map((t) => squash(t).replace(/^[a-z_]+\s+/, '').trim());
      await page.keyboard.press('Escape');
      await settleOverlays(page);
      if (!items.length) throw defect('the row menu of a CONVERTED lead opens with zero items (trigger is enabled)');
      return items.join(' | ');
    }, { hypothesis: 'H-CRM-015' });

    await runCheck(ctx, 'leads.list.menu.mark-contacted', async () => {
      const lead = await ensure(ctx, 'lead');
      await openLeadRowMenu(page, lead.title);
      await page.getByRole('menuitem', { name: 'Mark Contacted' }).click();
      await expectApiStatus(api, lead.id, 'CONTACTED');
      await expectNoSnackbar(page);
    });

    await runCheck(ctx, 'leads.list.menu.convert-uses-mat-dialog', async () => {
      const lead = await leadIn(ctx, 'QUALIFIED');
      await openLeadRowMenu(page, lead.title);
      await expectNoNativeDialog(page, () => page.getByRole('menuitem', { name: 'Convert to Deal' }).click());
      await confirmMatDialog(page, { title: 'Convert lead', message: `Convert "${lead.title}" to a deal?`, click: 'Convert' });
      await page.waitForURL(/\/deals\/(\d+)$/, { timeout: 15000 });
      const dealId = page.url().match(/\/deals\/(\d+)$/)[1];
      api.track('deal', dealId, `/api/v1/deals/${dealId}`);
      await expectApiStatus(api, lead.id, 'CONVERTED');
      return `-> /deals/${dealId}`;
    });

    await runCheck(ctx, 'leads.list.menu.mark-lost-dialog', async () => {
      const lead = await ensure(ctx, 'lead');
      await openLeadRowMenu(page, lead.title);
      await page.getByRole('menuitem', { name: 'Mark Lost' }).click();
      const dialog = scopeLocator(page, detail.forms[0].scope);
      await controlLocator(dialog, detail.forms[0].fields[0]).fill('Lost from the list (UAT)');
      await dialog.getByRole('button', { name: 'Mark as Lost', exact: true }).click();
      const dto = await expectApiStatus(api, lead.id, 'LOST');
      if (dto.lostReason !== 'Lost from the list (UAT)') throw new Error(`lostReason is "${dto.lostReason}"`);
    });

    await runCheck(ctx, 'leads.list.menu.delete-uses-mat-dialog', async () => {
      const lead = await ensure(ctx, 'lead');
      await openLeadRowMenu(page, lead.title);
      await expectNoNativeDialog(page, () => page.getByRole('menuitem', { name: 'Delete' }).click());
      await confirmMatDialog(page, { title: 'Delete lead', message: `Delete lead "${lead.title}"?`, click: 'Cancel' });
      if (await isGone(api, `${API}/${lead.id}`)) throw new Error('record was deleted although the dialog was cancelled');
      await openLeadRowMenu(page, lead.title);
      await page.getByRole('menuitem', { name: 'Delete' }).click();
      await confirmMatDialog(page, { title: 'Delete lead', click: 'Delete' });
      await waitUntil(() => isGone(api, `${API}/${lead.id}`), Boolean, { timeoutMs: 8000, describe: () => 'record still readable after confirming delete' });
      api.untrack('lead', lead.id);
      await expectNoSnackbar(page);
    });

    // ── form behaviour ────────────────────────────────────────────────────────
    await runCheck(ctx, 'leads.form.cancel-returns-to-list', async () => {
      await goto(page, '/leads/new');
      await fillField(page, formScope(), field('Title'), 'Discarded');
      await formScope().getByRole('button', { name: 'Cancel', exact: true }).click();
      await page.waitForURL((url) => url.pathname === list.path);
    });

    const clearButton = (label) => formFieldLocator(formScope(), field(label)).getByRole('button', { name: 'Clear', exact: true });

    await runCheck(ctx, 'leads.form.autocomplete-pick-and-clear', async () => {
      const title = uniqueName(runId, 'lead');
      await goto(page, '/leads/new');
      await fillField(page, formScope(), field('Title'), title);
      for (const label of ['Contact', 'Organization']) {
        if (await clearButton(label).isVisible()) throw new Error(`"Clear" on ${label} is visible before anything is picked`);
      }
      await fillField(page, formScope(), field('Contact'), contact.lastName);
      await fillField(page, formScope(), field('Organization'), org.name);
      const shown = await readField(formScope(), field('Contact'));
      if (shown !== contactName) throw new Error(`picked contact displays as "${shown}", expected "${contactName}"`);
      await clearButton('Organization').waitFor({ state: 'visible' });
      await clearButton('Contact').click();
      await waitUntil(() => readField(formScope(), field('Contact')), (v) => v === '', { describe: (v) => `Contact still holds "${v}" after Clear` });
      await formScope().getByRole('button', { name: 'Create', exact: true }).click();
      await page.waitForURL(DETAIL_URL, { timeout: 15000 });
      const id = page.url().match(DETAIL_URL)[1];
      api.track('lead', id, `${API}/${id}`);
      await expectNoSnackbar(page);
      const dto = await api.get(`${API}/${id}`);
      if (dto.organizationId !== org.id) throw new Error(`organizationId is ${dto.organizationId}, picked ${org.id}`);
      if (dto.contactId != null) throw new Error(`contactId is ${dto.contactId} although the contact was cleared`);
      return `organizationId=${dto.organizationId}, contactId=null after Clear`;
    });

    await runCheck(ctx, 'leads.form.contact-pick-persists', async () => {
      const title = uniqueName(runId, 'lead');
      await goto(page, '/leads/new');
      await fillField(page, formScope(), field('Title'), title);
      await fillField(page, formScope(), field('Contact'), contact.lastName);
      await formScope().getByRole('button', { name: 'Create', exact: true }).click();
      await page.waitForURL(DETAIL_URL, { timeout: 15000 });
      const id = page.url().match(DETAIL_URL)[1];
      api.track('lead', id, `${API}/${id}`);
      const dto = await api.get(`${API}/${id}`);
      if (dto.contactId !== contact.id) throw new Error(`contactId is ${dto.contactId}, picked ${contact.id}`);
      if (dto.priority !== 'MEDIUM') throw new Error(`untouched Priority saved as ${dto.priority}, expected the MEDIUM default`);
      return `contactId=${dto.contactId}, priority=${dto.priority}`;
    });

    // H-CRM-023: typed-but-not-picked autocomplete text is dropped without a warning.
    await runCheck(ctx, 'leads.form.organization-typed-not-picked', async () => {
      const title = uniqueName(runId, 'lead');
      await goto(page, '/leads/new');
      await fillField(page, formScope(), field('Title'), title);
      const responded = page.waitForResponse((r) => /organizations\/search/.test(r.url()), { timeout: 8000 }).catch(() => null);
      await controlLocator(formScope(), field('Organization')).fill(org.name);
      await responded;
      await page.keyboard.press('Escape');
      await settleOverlays(page);
      await formScope().getByRole('button', { name: 'Create', exact: true }).click();
      await page.waitForURL(DETAIL_URL, { timeout: 15000 });
      const id = page.url().match(DETAIL_URL)[1];
      api.track('lead', id, `${API}/${id}`);
      const dto = await api.get(`${API}/${id}`);
      if (dto.organizationId == null) {
        throw defect(`typed "${org.name}" (an exact match) without picking it: saved with organizationId=null and no warning`);
      }
      return `organizationId=${dto.organizationId}`;
    }, { hypothesis: 'H-CRM-023' });

    // H-CRM-034: edit mode patches *names* into controls whose displayWith expects DTOs.
    await runCheck(ctx, 'leads.form.edit-shows-linked-records', async () => {
      await goto(page, `/leads/${full.id}/edit`);
      await waitUntil(() => readField(formScope(), field('Title')), (v) => v === full.title, { describe: (v) => `Title holds "${v}"` });
      let shown = { contact: '', org: '' };
      await waitUntil(
        async () => {
          shown = {
            contact: await readField(formScope(), field('Contact')),
            org: await readField(formScope(), field('Organization')),
          };
          return shown;
        },
        (v) => v.contact === contactName && v.org === org.name,
        { timeoutMs: 2500 },
      ).catch(() => null);
      if (shown.contact !== contactName || shown.org !== org.name) {
        throw defect(`lead is linked to "${contactName}" / "${org.name}" but the edit form shows Contact="${shown.contact}", Organization="${shown.org}"`);
      }
    }, { hypothesis: 'H-CRM-034' });

    // H-CRM-016: no Validators.min(0) on Estimated Value although the API is @PositiveOrZero.
    await runCheck(ctx, 'leads.form.negative-estimated-value-rejected', async () => {
      const title = uniqueName(runId, 'lead');
      await goto(page, '/leads/new');
      await fillField(page, formScope(), field('Title'), title);
      await fillField(page, formScope(), field('Estimated Value'), '-5');
      await page.keyboard.press('Tab');
      const submit = formScope().getByRole('button', { name: 'Create', exact: true });
      const error = formFieldLocator(formScope(), field('Estimated Value')).locator('mat-error').first();
      const blockedByForm = await waitUntil(async () => !(await submit.isEnabled()) || (await error.isVisible()), Boolean, { timeoutMs: 1500 })
        .catch(() => false);
      if (blockedByForm) return 'the form rejects a negative value';
      const responded = page.waitForResponse((r) => r.url().endsWith(API) && r.request().method() === 'POST', { timeout: 8000 }).catch(() => null);
      await submit.click();
      const response = await responded;
      const status = response?.status();
      let saved = '';
      if (status && status < 300) {
        await page.waitForURL(DETAIL_URL, { timeout: 15000 });
        const id = page.url().match(DETAIL_URL)[1];
        api.track('lead', id, `${API}/${id}`);
        saved = ` and the lead was SAVED with estimatedValue=${(await api.get(`${API}/${id}`)).estimatedValue}`;
      }
      await dismissSnackbars(page);
      throw defect(`form accepts -5 with no mat-error and an enabled Create; POST ${API} answered ${status ?? 'nothing'}${saved}`);
    }, { hypothesis: 'H-CRM-016' });
  },
};
