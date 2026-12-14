const types = [
  ['SAAS_FLAT_RATE', 'SUBSCRIPTION', 'Cloud'],
  ['SAAS_SEAT_NAMED', 'SUBSCRIPTION', 'Seat'],
  ['SUPPORT_PREMIUM', 'SUPPORT', 'Support'],
  ['TRAINING', 'SERVICES', 'Training'],
  ['ADD_ON_STORAGE', 'ADD_ON', 'Storage'],
];
const regions = ['NA', 'EMEA', 'APAC', 'LATAM', 'GLOBAL'];
const segments = ['STARTUP', 'SMB', 'MID_MARKET', 'ENTERPRISE', 'STRATEGIC'];

export async function seedCatalog({ api, manifest, save }) {
  const accounts = manifest.crm?.accounts;
  if (!accounts || accounts.length < 30) throw new Error('Seed CRM accounts first');
  const catalog = manifest.catalog = { region: 'DEMO-NA' };

  // Reconcile against the API even after losing a local checkpoint or interrupting a run.
  async function ensureRows(path, key, bodies) {
    const existing = new Map();
    for (let page = 0; ; page++) {
      const result = await api.get(path + '?size=100&page=' + page);
      for (const row of result.content) existing.set(row[key], row);
      if (result.last || !result.content.length) break;
    }
    const rows = [];
    for (const body of bodies) {
      const prior = existing.get(body[key]);
      if (prior && ((body.name && prior.name !== body.name) ||
          (body.productId && prior.productId !== body.productId) || prior.isDefault)) {
        throw new Error('Conflicting demo key at ' + path + ': ' + body[key]);
      }
      rows.push(prior ?? await api.post(path, body));
    }
    return rows;
  }

  const products = catalog.products = await ensureRows('/api/v1/products', 'sku',
    Array.from({ length: 60 }, (_, i) => {
      const bundle = i >= 50;
      const [productType, category, label] = types[bundle ? 0 : i % types.length];
      const number = String(i + 1).padStart(3, '0');
      return {
        sku: 'DEMO-SKU-' + number, name: 'DEMO ' + (bundle ? 'Suite' : label) + ' ' + number,
        productType, category, bundle, listPrice: bundle ? 500 + i : 25 + i * 5, currency: 'USD',
      };
    }));
  catalog.customers = await ensureRows('/api/v1/pricing-customers', 'externalId',
    accounts.slice(0, 30).map(({ name, uuid }, i) => ({
      externalId: uuid, name, segment: segments[i % 5], region: regions[i % 4], annualRevenue: 250000 * (i + 1),
    })));
  save();

  catalog.bundles = await ensureRows('/api/v1/product-bundles', 'name',
    products.slice(50).map(({ id, name }) => ({ productId: id, name, minItems: 1, maxItems: 3 })));
  for (const [i, bundle] of catalog.bundles.entries()) {
    for (let j = 0; j < 3; j++) {
      const productId = products[i * 5 + j].id;
      if (bundle.items?.some(item => item.productId === productId)) continue;
      catalog.bundles[i] = await api.post('/api/v1/product-bundles/' + bundle.id + '/items',
        { productId, quantity: 1, optional: j === 2, sortOrder: j });
    }
  }
  for (const [i, product] of products.entries()) {
    if (product.status === 'DRAFT') products[i] = await api.post('/api/v1/products/' + product.id + '/activate');
  }
  save();

  catalog.ruleSets = await ensureRows('/api/v1/rule-sets', 'name', Array.from({ length: 10 }, (_, i) => ({
    name: 'DEMO ' + segments[i % 5] + (i < 5 ? ' acquisition' : ' renewal'),
    description: 'Synthetic draft for pricing UAT', engineType: 'DROOLS',
  })));
  catalog.priceBooks = await ensureRows('/api/v1/price-books', 'region', regions.map(region => ({
    name: 'DEMO ' + region + ' USD', region: 'DEMO-' + region, isDefault: false, currency: 'USD',
  })));
  for (const book of catalog.priceBooks) {
    // Catalog lookup uses SKUs. Quote configuration preflight also needs numeric product IDs.
    const entries = await ensureRows('/api/v1/price-books/' + book.id + '/entries', 'productExternalId',
      products.flatMap(({ id, sku, listPrice }) => (book.region === catalog.region ? [sku, String(id)] : [sku])
        .map(productExternalId => ({ productExternalId, listPrice, currency: 'USD' }))));
    book.entryCount = entries.length;
  }
  save();
}
