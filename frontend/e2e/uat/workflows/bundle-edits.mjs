import assert from 'node:assert/strict';
import { goto } from '../../lib/browser.mjs';
import { defect, runCheck } from '../../lib/health.mjs';
import { ensure, uniqueName } from '../fixtures.mjs';

const API = '/api/v1/product-bundles';

export function verifyBundleEdit(actual, expected) {
  const { id, productId, name, items } = actual;
  const persisted = items.map(({ id, productId, quantity, optional, sortOrder }) =>
    ({ id, productId, quantity, optional, sortOrder }));
  assert.deepEqual({ id, productId, name, items: persisted }, expected);
}

async function seed(ctx) {
  const parent = await ensure(ctx, 'product');
  const name = uniqueName(ctx.runId, 'bundle');
  const bundle = await ctx.api.post(API, { productId: parent.id, name, discountType: 'NONE' });
  assert.ok(bundle.id);
  ctx.api.track('bundle', bundle.id, `${API}/${bundle.id}`);
  const path = `/product-bundles/${bundle.id}`;
  await goto(ctx.page, path);
  await ctx.page.getByRole('heading', { name, exact: true }).waitFor();
  return { path, expected: { id: bundle.id, productId: parent.id, name, items: [] } };
}

async function verify(ctx, path, expected) {
  const saved = await ctx.api.get(`${API}/${expected.id}`);
  try {
    verifyBundleEdit(saved, expected);
  } catch (error) {
    throw defect(error.message);
  }
  await goto(ctx.page, path);
  await ctx.page.getByRole('heading', { name: expected.name, exact: true }).waitFor();
}

export async function runBundleEdits(ctx) {
  const { page, api } = ctx;
  const button = (scope, name) => scope.getByRole('button', { name, exact: true });
  const dialog = page.getByRole('dialog');

  await runCheck(ctx, 'product-bundles.edit.metadata', async () => {
    const { path, expected } = await seed(ctx);
    await button(page, 'Edit bundle').click();
    expected.name += '-edited';
    await dialog.getByRole('textbox', { name: 'Name' }).fill(expected.name);
    await button(dialog, 'Save').click();
    await dialog.waitFor({ state: 'hidden' });
    await verify(ctx, path, expected);
    return 'Edited name persisted with the original parent';
  }, { hypothesis: 'H-CPQ-P-010' });

  await runCheck(ctx, 'product-bundles.edit.item', async () => {
    const child = await ensure(ctx, 'product');
    const { path, expected } = await seed(ctx);
    await button(page, 'Add item').click();
    await dialog.getByRole('spinbutton', { name: 'Product ID' }).fill(String(child.id));
    await button(dialog, 'Add').click();
    await dialog.waitFor({ state: 'hidden' });
    const row = page.getByRole('row').filter({
      has: page.getByRole('cell', { name: String(child.id), exact: true }),
    });
    await row.waitFor();
    const added = await api.get(`${API}/${expected.id}`);
    assert.equal(added.items.length, 1);
    assert.equal(added.items[0].productId, child.id);
    const item = { id: added.items[0].id, productId: child.id, quantity: 3, optional: true, sortOrder: 8 };
    expected.items.push(item);
    await button(row, 'Edit').click();
    const quantity = dialog.getByRole('spinbutton', { name: 'Quantity' });
    await quantity.fill('0');
    assert.ok(await button(dialog, 'Save').isDisabled(), 'zero quantity must be refused');
    await quantity.fill(String(item.quantity));
    await dialog.getByRole('spinbutton', { name: 'Sort order' }).fill(String(item.sortOrder));
    await dialog.getByRole('checkbox', { name: 'Optional item' }).check();
    await button(dialog, 'Save').click();
    await dialog.waitFor({ state: 'hidden' });
    await verify(ctx, path, expected);
    await row.waitFor();
    assert.deepEqual((await row.getByRole('cell').allInnerTexts()).slice(0, 4),
      [String(child.id), '3', 'Yes', '8']);
    await button(row, 'Remove').click();
    await button(dialog, 'Remove').click();
    await page.getByText('No items', { exact: true }).waitFor();
    await verify(ctx, path, { ...expected, items: [] });
    return 'Item identity, quantity, optional status and order persisted before removal';
  }, { hypothesis: 'H-CPQ-P-011' });
}
