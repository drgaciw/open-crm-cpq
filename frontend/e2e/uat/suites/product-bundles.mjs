/**
 * Product bundles suite: list shell, New Product Bundle & Add bundle item field contracts,
 * UI create/detail/delete CRUD, Product ID filter + paginator verification (H-CPQ-P-008),
 * bundle metadata edit persistence (H-CPQ-P-010), and bundle item add/edit/remove persistence
 * (H-CPQ-P-011).
 */
import { goto } from '../../lib/browser.mjs';
import { unwrap } from '../../lib/api.mjs';
import { runSteps, defect, waitUntil } from '../../lib/health.mjs';
import { scopeLocator, controlLocator, fillField } from '../../lib/fields.mjs';
import { confirmMatDialog } from '../../lib/dialogs.mjs';
import { expectSnackbar } from '../../lib/overlays.mjs';
import { ensure, uniqueName } from '../fixtures.mjs';
import { squash, expectGone } from '../lib/suite-helpers.mjs';
import { list, detail, itemDialog } from '../specs/product-bundles.mjs';
import { runShell } from '../runners/shell.mjs';
import { runFieldContract, openForm } from '../runners/fieldContract.mjs';

const API = '/api/v1/product-bundles';
const field = (form, label) => form.fields.find((f) => f.label === label);

/**
 * Unwrap raw arrays, `ApiResponse<T>` envelopes (`{ success, data }`), and paged bodies
 * returned by Playwright `response.json()` on `/api/v1/product-bundles/**`.
 */
export function extractBundleRows(payload) {
  const data = unwrap(payload);
  if (Array.isArray(data)) return data;
  if (Array.isArray(data?.content)) return data.content;
  return [];
}

/**
 * Pure evaluator for H-CPQ-P-008 (`product-bundles.filter.paginator-shows-all-rows`):
 * `listByProductId()` is unpaginated, so a defect exists only when the filtered table withholds
 * rows returned by the API or offers an enabled "Next page" button.
 */
export function evaluateFilteredPaginator({ apiRowCount, renderedRowCount, nextPageEnabled }) {
  if (!Number.isFinite(apiRowCount) || apiRowCount < 1) {
    throw new Error(`Product ID filter returned ${apiRowCount} API row(s); expected at least 1`);
  }
  if (renderedRowCount < apiRowCount) {
    throw defect(`filtered table rendered ${renderedRowCount} of ${apiRowCount} API rows`);
  }
  if (nextPageEnabled) {
    throw defect(`Next page button is enabled while Product ID filter returned all ${apiRowCount} row(s)`);
  }
  return `${renderedRowCount}/${apiRowCount} row(s) shown; Next page disabled`;
}

/**
 * Pure validator for H-CPQ-P-010 (`product-bundles.metadata.edit-persists`):
 * confirms edited metadata persisted in the API response while parent `productId` stayed unchanged.
 */
export function verifyBundleMetadataPersistence(actual, expected) {
  const diffs = [];
  if (Number(actual?.productId) !== Number(expected.productId)) {
    diffs.push(`productId=${actual?.productId} (expected unchanged ${expected.productId})`);
  }
  if (actual?.name !== expected.name) {
    diffs.push(`name="${actual?.name}" (expected "${expected.name}")`);
  }
  if ((actual?.description ?? '') !== (expected.description ?? '')) {
    diffs.push(`description="${actual?.description}" (expected "${expected.description}")`);
  }
  if (actual?.discountType !== expected.discountType) {
    diffs.push(`discountType="${actual?.discountType}" (expected "${expected.discountType}")`);
  }
  if (Number(actual?.discountValue) !== Number(expected.discountValue)) {
    diffs.push(`discountValue=${actual?.discountValue} (expected ${expected.discountValue})`);
  }
  if (Number(actual?.minItems) !== Number(expected.minItems)) {
    diffs.push(`minItems=${actual?.minItems} (expected ${expected.minItems})`);
  }
  if (Number(actual?.maxItems) !== Number(expected.maxItems)) {
    diffs.push(`maxItems=${actual?.maxItems} (expected ${expected.maxItems})`);
  }
  if (diffs.length) {
    throw defect(`bundle metadata did not persist cleanly: ${diffs.join('; ')}`);
  }
  return `name="${actual.name}", discount=${actual.discountType} ${actual.discountValue}, items=${actual.minItems}-${actual.maxItems}, productId=${actual.productId} unchanged`;
}

/**
 * Pure validator for H-CPQ-P-011 (`product-bundles.items.add-edit-remove-persists`):
 * confirms an added/edited bundle item persisted with the expected quantity, optional flag, and sortOrder.
 */
export function verifyBundleItemPersistence(items, expected) {
  const listItems = Array.isArray(items) ? items : [];
  const item = listItems.find(
    (candidate) => Number(candidate.productId) === Number(expected.productId)
      && (expected.id === undefined || Number(candidate.id) === Number(expected.id)),
  );
  if (!item) {
    throw defect(`bundle item for product ${expected.productId} not persisted in API response`);
  }
  const diffs = [];
  if (Number(item.quantity) !== Number(expected.quantity)) {
    diffs.push(`quantity=${item.quantity} (expected ${expected.quantity})`);
  }
  if (Boolean(item.optional) !== Boolean(expected.optional)) {
    diffs.push(`optional=${item.optional} (expected ${expected.optional})`);
  }
  if (Number(item.sortOrder) !== Number(expected.sortOrder)) {
    diffs.push(`sortOrder=${item.sortOrder} (expected ${expected.sortOrder})`);
  }
  if (diffs.length) {
    throw defect(`bundle item edits did not persist: ${diffs.join('; ')}`);
  }
  return {
    item,
    detail: `product ${item.productId} qty=${item.quantity} optional=${item.optional} sort=${item.sortOrder}`,
  };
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
  await goto(page, `/product-bundles/${id}`);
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
  id: 'product-bundles',
  backend: 'product',

  async run(ctx) {
    const { page, api, runId } = ctx;
    const createForm = list.forms[0];

    // Run-isolated parent and child products so bundle checks never touch DEMO-* records.
    const parentProduct = await ensure(ctx, 'product');
    const itemProduct = await ensure(ctx, 'product');

    await runShell(ctx, list);
    await runFieldContract(ctx, list, createForm);

    const state = {
      id: null,
      name: uniqueName(runId, 'bundle'),
      updatedName: uniqueName(runId, 'bundle-edited'),
      description: 'Created by product-bundles UAT suite.',
      updatedDescription: 'Updated bundle description persisted across reload.',
      discountType: 'PERCENTAGE',
      updatedDiscountType: 'FIXED_AMOUNT',
      discountValue: 12.5,
      updatedDiscountValue: 25,
      minItems: 1,
      updatedMinItems: 0,
      maxItems: 5,
      updatedMaxItems: 6,
    };

    await runSteps(ctx, [
      {
        id: 'product-bundles.crud.create',
        run: async () => {
          const scope = await openForm(ctx, list, createForm);
          await fillField(page, scope, field(createForm, 'Product ID'), String(parentProduct.id));
          await fillField(page, scope, field(createForm, 'Name'), `  ${state.name}  `);
          await fillField(page, scope, field(createForm, 'Description (optional)'), state.description);
          await fillField(page, scope, field(createForm, 'Discount type'), state.discountType);
          await fillField(page, scope, field(createForm, 'Discount value'), String(state.discountValue));
          await fillField(page, scope, field(createForm, 'Min items'), String(state.minItems));
          await fillField(page, scope, field(createForm, 'Max items'), String(state.maxItems));

          const createdResp = page.waitForResponse(
            (r) => r.request().method() === 'POST' && new URL(r.url()).pathname === API && r.ok(),
            { timeout: 15000 },
          );
          await scope.getByRole('button', { name: 'Create', exact: true }).click();
          await createdResp;
          await page.waitForURL(/\/product-bundles\/(\d+)$/, { timeout: 15000 });
          state.id = page.url().match(/\/product-bundles\/(\d+)$/)[1];
          api.track('productBundle', state.id, `${API}/${state.id}`);

          await expectSnackbar(page, 'Bundle created').catch(() => {});
          const stored = await api.get(`${API}/${state.id}`);
          verifyBundleMetadataPersistence(stored, {
            productId: parentProduct.id,
            name: state.name,
            description: state.description,
            discountType: state.discountType,
            discountValue: state.discountValue,
            minItems: state.minItems,
            maxItems: state.maxItems,
          });
          return `${state.name} -> id ${state.id} (product ${parentProduct.id})`;
        },
      },
      {
        id: 'product-bundles.crud.detail-card',
        run: async () => {
          const detailPath = `/product-bundles/${state.id}`;
          await runShell(ctx, detail, { path: detailPath, heading: state.name });
          await openDetail(page, state.id, state.name);

          const checks = [
            ['Product ID', String(parentProduct.id)],
            ['Discount type', state.discountType],
            ['Discount value', String(state.discountValue)],
            ['Min items', String(state.minItems)],
            ['Max items', String(state.maxItems)],
            ['Description', state.description],
          ];
          for (const [label, expected] of checks) {
            const actual = await detailValue(page, label);
            if (actual !== expected) {
              throw new Error(`detail card "${label}" shows "${actual}", expected "${expected}"`);
            }
          }
          return `verified ${checks.length} detail fields`;
        },
      },
      {
        id: 'product-bundles.filter.paginator-shows-all-rows',
        hypothesis: 'H-CPQ-P-008',
        continueOnFail: true,
        run: async () => {
          await goto(page, list.path);
          const filterInput = page.getByRole('spinbutton', { name: 'Filter by product ID', exact: true });
          await filterInput.waitFor({ state: 'visible' });
          await filterInput.fill(String(parentProduct.id));

          const filterPath = `${API}/product/${parentProduct.id}`;
          const [response] = await Promise.all([
            page.waitForResponse(
              (r) => r.request().method() === 'GET' && new URL(r.url()).pathname === filterPath && r.ok(),
              { timeout: 15000 },
            ),
            page.getByRole('button', { name: 'Apply product ID filter', exact: true }).click(),
          ]);

          const apiRows = extractBundleRows(await response.json());
          const apiRowCount = apiRows.length;
          await page.getByRole('row').filter({ hasText: state.name }).first().waitFor({ state: 'visible' });

          const rows = page.locator('tr.table-row');
          await waitUntil(() => rows.count(), (n) => n >= apiRowCount, {
            timeoutMs: 5000,
            describe: (n) => `rendered ${n} row(s), API returned ${apiRowCount}`,
          }).catch(() => {});
          const renderedRowCount = await rows.count();

          const nextBtn = page.getByRole('button', { name: 'Next page', exact: true });
          await nextBtn.waitFor({ state: 'visible' });
          const nextPageEnabled = await nextBtn.isEnabled();

          const summary = evaluateFilteredPaginator({ apiRowCount, renderedRowCount, nextPageEnabled });

          // Clear filter and confirm the Clear button disappears.
          await page.getByRole('button', { name: 'Clear', exact: true }).click();
          await waitUntil(() => filterInput.inputValue(), (v) => v === '', {
            describe: (v) => `product ID filter stayed "${v}" after Clear`,
          });
          return summary;
        },
      },
      {
        id: 'product-bundles.metadata.edit-persists',
        hypothesis: 'H-CPQ-P-010',
        continueOnFail: true,
        run: async () => {
          await openDetail(page, state.id, state.name);
          await page.getByRole('button', { name: 'Edit bundle', exact: true }).click();
          const dialog = scopeLocator(page, { kind: 'dialog', title: 'Edit Product Bundle' });
          await dialog.waitFor({ state: 'visible' });

          const productIdControl = controlLocator(dialog, field(createForm, 'Product ID'));
          if (!(await productIdControl.isDisabled())) {
            throw defect('Edit Product Bundle dialog leaves Product ID editable instead of locked');
          }

          await fillField(page, dialog, field(createForm, 'Name'), state.updatedName);
          await fillField(page, dialog, field(createForm, 'Description (optional)'), state.updatedDescription);
          await fillField(page, dialog, field(createForm, 'Discount type'), state.updatedDiscountType);
          await fillField(page, dialog, field(createForm, 'Discount value'), String(state.updatedDiscountValue));
          await fillField(page, dialog, field(createForm, 'Min items'), String(state.updatedMinItems));
          await fillField(page, dialog, field(createForm, 'Max items'), String(state.updatedMaxItems));

          const savedResp = page.waitForResponse(
            (r) => r.request().method() === 'PUT' && new URL(r.url()).pathname === `${API}/${state.id}` && r.ok(),
            { timeout: 15000 },
          );
          await dialog.getByRole('button', { name: 'Save', exact: true }).click();
          await savedResp;
          await dialog.waitFor({ state: 'hidden' });
          await expectSnackbar(page, 'Bundle updated').catch(() => {});

          // Reload from scratch and assert UI + API persistence with unchanged productId.
          await openDetail(page, state.id, state.updatedName);
          const expected = {
            productId: parentProduct.id,
            name: state.updatedName,
            description: state.updatedDescription,
            discountType: state.updatedDiscountType,
            discountValue: state.updatedDiscountValue,
            minItems: state.updatedMinItems,
            maxItems: state.updatedMaxItems,
          };

          const uiProductId = await detailValue(page, 'Product ID');
          const uiDiscountType = await detailValue(page, 'Discount type');
          const uiDescription = await detailValue(page, 'Description');
          if (uiProductId !== String(expected.productId) || uiDiscountType !== expected.discountType || uiDescription !== expected.description) {
            throw defect(`reloaded UI shows productId=${uiProductId}, discountType=${uiDiscountType}, description="${uiDescription}"`);
          }

          const stored = await api.get(`${API}/${state.id}`);
          state.name = state.updatedName;
          return verifyBundleMetadataPersistence(stored, expected);
        },
      },
      {
        id: 'product-bundles.items.add-edit-remove-persists',
        hypothesis: 'H-CPQ-P-011',
        continueOnFail: true,
        run: async () => {
          const detailPath = `/product-bundles/${state.id}`;
          const itemSpec = itemDialog(detailPath);
          const itemForm = itemSpec.forms[0];
          await runFieldContract(ctx, itemSpec, itemForm);

          await openDetail(page, state.id, state.name);
          await page.getByRole('button', { name: 'Add item', exact: true }).click();
          const addDialog = scopeLocator(page, { kind: 'dialog', title: 'Add bundle item' });
          await addDialog.waitFor({ state: 'visible' });

          await fillField(page, addDialog, field(itemForm, 'Product ID'), String(itemProduct.id));
          await fillField(page, addDialog, field(itemForm, 'Quantity'), '2');
          await fillField(page, addDialog, field(itemForm, 'Sort order'), '1');
          await fillField(page, addDialog, field(itemForm, 'Optional item'), false);

          const addedResp = page.waitForResponse(
            (r) => r.request().method() === 'POST' && new URL(r.url()).pathname === `${API}/${state.id}/items` && r.ok(),
            { timeout: 15000 },
          );
          await addDialog.getByRole('button', { name: 'Add', exact: true }).click();
          await addedResp;
          await addDialog.waitFor({ state: 'hidden' });
          await expectSnackbar(page, 'Bundle item added').catch(() => {});

          const itemRow = page.locator('.items-table tbody tr').filter({ hasText: String(itemProduct.id) }).first();
          await itemRow.waitFor({ state: 'visible' });

          // Edit item: quantity 2 -> 4, optional false -> true, sortOrder 1 -> 3.
          await itemRow.getByRole('button', { name: 'Edit', exact: true }).click();
          const editDialog = scopeLocator(page, { kind: 'dialog', title: 'Edit bundle item' });
          await editDialog.waitFor({ state: 'visible' });

          const editProductControl = controlLocator(editDialog, field(itemForm, 'Product ID'));
          if (!(await editProductControl.isDisabled())) {
            throw defect('Edit bundle item dialog leaves Product ID editable');
          }

          await fillField(page, editDialog, field(itemForm, 'Quantity'), '4');
          await fillField(page, editDialog, field(itemForm, 'Sort order'), '3');
          await fillField(page, editDialog, field(itemForm, 'Optional item'), true);

          const editedResp = page.waitForResponse(
            (r) => r.request().method() === 'PUT' && new URL(r.url()).pathname.startsWith(`${API}/${state.id}/items/`) && r.ok(),
            { timeout: 15000 },
          );
          await editDialog.getByRole('button', { name: 'Save', exact: true }).click();
          await editedResp;
          await editDialog.waitFor({ state: 'hidden' });
          await expectSnackbar(page, 'Bundle item updated').catch(() => {});

          // Reload and verify UI + API persistence.
          await openDetail(page, state.id, state.name);
          const reloadedRow = page.locator('.items-table tbody tr').filter({ hasText: String(itemProduct.id) }).first();
          await reloadedRow.waitFor({ state: 'visible' });
          const rowText = squash(await reloadedRow.innerText());
          if (!rowText.includes('4') || !rowText.includes('Yes') || !rowText.includes('3')) {
            throw defect(`reloaded item row reads "${rowText}", expected qty 4, Optional Yes, sort 3`);
          }

          const stored = await api.get(`${API}/${state.id}`);
          const { item, detail: itemSummary } = verifyBundleItemPersistence(stored.items, {
            productId: itemProduct.id,
            quantity: 4,
            optional: true,
            sortOrder: 3,
          });

          // Remove the item via UI and confirm it disappears from UI + API.
          const removedResp = page.waitForResponse(
            (r) => r.request().method() === 'DELETE' && new URL(r.url()).pathname === `${API}/${state.id}/items/${item.id}` && r.ok(),
            { timeout: 15000 },
          );
          await reloadedRow.getByRole('button', { name: 'Remove', exact: true }).click();
          await confirmMatDialog(page, {
            title: 'Remove item',
            message: new RegExp(`Remove product ${itemProduct.id} from this bundle\\?`),
            click: 'Remove',
          });
          await removedResp;
          await expectSnackbar(page, 'Bundle item removed').catch(() => {});
          await reloadedRow.waitFor({ state: 'detached', timeout: 10000 });

          const afterRemove = await api.get(`${API}/${state.id}`);
          const stillPresent = (afterRemove.items ?? []).some((candidate) => Number(candidate.id) === Number(item.id));
          if (stillPresent) {
            throw defect(`bundle item ${item.id} still present in API after Remove`);
          }
          return `${itemSummary}; removed cleanly`;
        },
      },
      {
        id: 'product-bundles.crud.delete',
        run: async () => {
          await openDetail(page, state.id, state.name);
          const deletedResp = page.waitForResponse(
            (r) => r.request().method() === 'DELETE' && new URL(r.url()).pathname === `${API}/${state.id}` && r.ok(),
            { timeout: 15000 },
          );
          await page.getByRole('button', { name: 'Delete', exact: true }).click();
          await confirmMatDialog(page, {
            title: 'Delete bundle',
            message: /Soft-delete ".+"\? It will be removed from the active bundle list\./,
            click: 'Delete',
          });
          await deletedResp;
          await page.waitForURL((url) => url.pathname === list.path, { timeout: 15000 });
          await expectSnackbar(page, 'Bundle deleted').catch(() => {});
          return expectGone(api, `${API}/${state.id}`);
        },
      },
    ]);
  },
};
