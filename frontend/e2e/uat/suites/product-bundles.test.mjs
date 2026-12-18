import { test } from 'node:test';
import assert from 'node:assert/strict';
import suite, {
  extractBundleRows,
  evaluateFilteredPaginator,
  verifyBundleMetadataPersistence,
  verifyBundleItemPersistence,
} from './product-bundles.mjs';

test('extractBundleRows unwraps ApiResponse envelopes, raw arrays, and paged bodies', () => {
  assert.deepEqual(extractBundleRows([{ id: 1 }]), [{ id: 1 }]);
  assert.deepEqual(extractBundleRows({ success: true, data: [{ id: 2 }, { id: 3 }] }), [{ id: 2 }, { id: 3 }]);
  assert.deepEqual(extractBundleRows({ success: true, data: { content: [{ id: 4 }] } }), [{ id: 4 }]);
  assert.deepEqual(extractBundleRows(null), []);
});

test('product-bundles suite exports expected id, backend, and run()', () => {
  assert.equal(suite.id, 'product-bundles');
  assert.equal(suite.backend, 'product');
  assert.equal(typeof suite.run, 'function');
});

test('evaluateFilteredPaginator passes when all API rows render and Next page is disabled', () => {
  const detail = evaluateFilteredPaginator({
    apiRowCount: 2,
    renderedRowCount: 2,
    nextPageEnabled: false,
  });
  assert.match(detail, /2\/2/);
  assert.match(detail, /Next page disabled/i);
});

test('evaluateFilteredPaginator throws Defect when filtered table withholds rows', () => {
  assert.throws(
    () => evaluateFilteredPaginator({
      apiRowCount: 3,
      renderedRowCount: 2,
      nextPageEnabled: false,
    }),
    (err) => err?.name === 'Defect' && /2 of 3/.test(err.message),
  );
});

test('evaluateFilteredPaginator throws Defect when Next page stays enabled on filtered list', () => {
  assert.throws(
    () => evaluateFilteredPaginator({
      apiRowCount: 2,
      renderedRowCount: 2,
      nextPageEnabled: true,
    }),
    (err) => err?.name === 'Defect' && /Next page/i.test(err.message),
  );
});

test('evaluateFilteredPaginator throws non-Defect Error when apiRowCount < 1', () => {
  assert.throws(
    () => evaluateFilteredPaginator({
      apiRowCount: 0,
      renderedRowCount: 0,
      nextPageEnabled: false,
    }),
    (err) => err?.name !== 'Defect' && /at least 1/i.test(err.message),
  );
});

test('verifyBundleMetadataPersistence passes when edited fields persist and productId is unchanged', () => {
  const detail = verifyBundleMetadataPersistence(
    {
      id: 42,
      productId: 101,
      name: 'UAT-RUN1-bundle-edited',
      description: 'Updated description',
      discountType: 'FIXED_AMOUNT',
      discountValue: 25,
      minItems: 2,
      maxItems: 6,
    },
    {
      productId: 101,
      name: 'UAT-RUN1-bundle-edited',
      description: 'Updated description',
      discountType: 'FIXED_AMOUNT',
      discountValue: 25,
      minItems: 2,
      maxItems: 6,
    },
  );
  assert.match(detail, /productId=101 unchanged/);
  assert.match(detail, /FIXED_AMOUNT/);
});

test('verifyBundleMetadataPersistence throws Defect if parent productId changed', () => {
  assert.throws(
    () => verifyBundleMetadataPersistence(
      {
        productId: 999,
        name: 'Edited',
        description: 'Desc',
        discountType: 'PERCENTAGE',
        discountValue: 10,
        minItems: 1,
        maxItems: 4,
      },
      {
        productId: 101,
        name: 'Edited',
        description: 'Desc',
        discountType: 'PERCENTAGE',
        discountValue: 10,
        minItems: 1,
        maxItems: 4,
      },
    ),
    (err) => err?.name === 'Defect' && /productId/.test(err.message),
  );
});

test('verifyBundleMetadataPersistence throws Defect if edited metadata fields did not persist', () => {
  assert.throws(
    () => verifyBundleMetadataPersistence(
      {
        productId: 101,
        name: 'Old name',
        description: 'Old desc',
        discountType: 'NONE',
        discountValue: 0,
        minItems: 1,
        maxItems: 5,
      },
      {
        productId: 101,
        name: 'New name',
        description: 'New desc',
        discountType: 'FIXED_AMOUNT',
        discountValue: 25,
        minItems: 2,
        maxItems: 6,
      },
    ),
    (err) => err?.name === 'Defect' && /name/.test(err.message) && /discountType/.test(err.message),
  );
});

test('verifyBundleItemPersistence passes when item quantity, optional, and sortOrder match', () => {
  const result = verifyBundleItemPersistence(
    [
      { id: 7, productId: 202, quantity: 4, optional: true, sortOrder: 3 },
    ],
    { productId: 202, quantity: 4, optional: true, sortOrder: 3 },
  );
  assert.equal(result.item.id, 7);
  assert.match(result.detail, /qty=4/);
  assert.match(result.detail, /optional=true/);
  assert.match(result.detail, /sort=3/);
});

test('verifyBundleItemPersistence throws Defect when item is missing from bundle', () => {
  assert.throws(
    () => verifyBundleItemPersistence(
      [{ id: 1, productId: 100, quantity: 1, optional: false, sortOrder: 0 }],
      { productId: 202, quantity: 4, optional: true, sortOrder: 3 },
    ),
    (err) => err?.name === 'Defect' && /product 202/i.test(err.message),
  );
});

test('verifyBundleItemPersistence throws Defect when edited item values did not persist', () => {
  assert.throws(
    () => verifyBundleItemPersistence(
      [{ id: 7, productId: 202, quantity: 2, optional: false, sortOrder: 1 }],
      { productId: 202, quantity: 4, optional: true, sortOrder: 3 },
    ),
    (err) => err?.name === 'Defect'
      && /quantity/.test(err.message)
      && /optional/.test(err.message)
      && /sortOrder/.test(err.message),
  );
});
