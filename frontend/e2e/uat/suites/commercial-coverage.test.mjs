import assert from 'node:assert/strict';
import test from 'node:test';

// Suite discovery and create-dialog checks for pricing-customers, product-bundles,
// and rule-sets now live in their dedicated *.test.mjs files (landed in #1440).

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
