import assert from 'node:assert/strict';
import test from 'node:test';

for (const [id, backend, path, title, action, form] of [
  ['pricing-customers', 'pricing', '/pricing-customers', 'Pricing customers', 'New pricing customer', 'create'],
  ['product-bundles', 'product', '/product-bundles', 'Product Bundles', 'New Bundle', 'new-bundle'],
  ['rule-sets', 'pricing', '/rule-sets?tab=sets', 'Rule sets', 'New rule set', 'create'],
]) {
  test(`deterministic UAT discovers ${id} and exercises its create dialog`, async () => {
    const { default: suite } = await import(`./${id}.mjs`);
    assert.equal(suite.id, id);
    assert.equal(suite.backend, backend);
    assert.ok(!suite.jev);
    const visited = [];
    const passed = [];
    const only = [`${id}.shell.heading`, `${id}.form.${form}.opens`];
    const page = {
      async goto(url) { visited.push(new URL(url).pathname + new URL(url).search); },
      async waitForLoadState() {},
      url: () => path,
      getByRole(role, { name } = {}) {
        return {
          first() { return this; },
          filter() { return this; },
          async waitFor() {},
          async innerText() { return title; },
          async click() { assert.deepEqual([role, name], ['button', action]); },
        };
      },
    };
    await suite.run({ page, only, report: {
      pass(check) { passed.push(check); },
      fail(check, detail) { assert.fail(`${check}: ${detail}`); },
    } });
    assert.deepEqual(visited, [path, path]);
    assert.deepEqual(passed, only);
  });
}

test('rule navigation opens the library and the separate set list shows rule counts', async () => {
  const { library, list } = await import('../specs/rule-sets.mjs');
  assert.equal(library.path, '/rule-sets');
  assert.equal(library.heading, 'All pricing rules');
  assert.ok(list.tables[0].columns.includes('Rules in set'));
});

test('bundle edits must preserve identity and persist every item field', async () => {
  const { verifyBundleEdit } = await import('../workflows/bundle-edits.mjs');
  const item = { id: 17, productId: 20, quantity: 3, optional: true, sortOrder: 8 };
  const expected = { id: 7, productId: 10, name: 'Edited', items: [item] };
  verifyBundleEdit({ ...expected, version: 2 }, expected);
  for (const changed of [{ productId: 11 }, { name: 'Old' }, { items: [] }, { items: [item, item] }]) {
    assert.throws(() => verifyBundleEdit({ ...expected, ...changed }, expected));
  }
  for (const changed of [{ id: 18 }, { productId: 21 }, { quantity: 1 }, { optional: false }, { sortOrder: 0 }]) {
    assert.throws(() => verifyBundleEdit({ ...expected, items: [{ ...item, ...changed }] }, expected));
  }
});
