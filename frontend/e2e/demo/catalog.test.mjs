import test from 'node:test';
import assert from 'node:assert/strict';
import { seedCatalog } from './catalog.mjs';

test('catalog resumes from API records without changing existing books or activating rules', async () => {
  const accounts = Array.from({ length: 30 }, (_, i) => ({ name: 'Account ' + i, uuid: 'customer-' + i }));
  const original = { id: 7, name: 'Standard', region: 'NA', isDefault: true };
  const data = new Map([['/api/v1/price-books', [original]]]);
  let writes = 0;
  const api = {
    async get(path) {
      const [base, query] = path.split('?');
      const page = Number(new URLSearchParams(query).get('page'));
      const rows = data.get(base) ?? [];
      const content = rows.slice(page * 9, page * 9 + 9);
      return { content, last: (page + 1) * 9 >= rows.length };
    },
    async post(path, body) {
      assert.ok(!body.isDefault && !path.includes('activate'));
      const row = { ...body, id: 10 + writes++ };
      if (path.endsWith('/items')) {
        const bundle = data.get('/api/v1/product-bundles').find(b => b.id === Number(path.split('/')[4]));
        (bundle.items ??= []).push(row);
        return bundle;
      } else {
        if (!data.has(path)) data.set(path, []);
        data.get(path).push(row);
      }
      return row;
    },
  };
  for (let i = 0; i < 2; i++) {
    const manifest = { crm: { accounts }, catalog: {} };
    await seedCatalog({ api, manifest, save() {} });
    const { products, bundles, customers, priceBooks, ruleSets } = manifest.catalog;
    assert.deepEqual([products.length, bundles.length, customers.length, priceBooks.length, ruleSets.length], [60, 10, 30, 5, 10]);
    assert.equal(customers[4].externalId, accounts[4].uuid);
    assert.equal(writes, 60 + 10 + 30 + 5 + 10 + 30 + 360);
    const entries = data.get('/api/v1/price-books/' + priceBooks[0].id + '/entries');
    for (const product of products) {
      assert.ok(entries.some(e => e.productExternalId === String(product.id)));
    }
    assert.equal(data.get('/api/v1/price-books')[0], original);
  }
});
