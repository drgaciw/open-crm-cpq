const base = '/api/v1/quotes';
const marker = 'Synthetic CRM/CPQ workflow sample';
const targets = [
  'DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'PENDING_APPROVAL',
  'CANCELLED', 'SENT', 'ACCEPTED', 'EXPIRED', 'PENDING_APPROVAL',
];

// Read back after each decision. A rejected tiered request returns its quote to DRAFT.
async function advanceDemoQuote(api, quote, target) {
  const path = base + '/' + quote.id;
  if (quote.status === 'DRAFT' && quote.approvalState !== 'REJECTED') {
    if (!quote.commercialDependencyDigest || quote.priceStale) {
      quote = await api.post(path + '/calculate');
    }
    if (target === 'CANCELLED') {
      await api.post(path + '/cancel');
    } else if (target !== 'DRAFT') {
      await api.post(path + '/approvals', { expectedVersion: quote.version });
    }
    quote = await api.get(path);
  }
  if (quote.status === 'PENDING_APPROVAL' && target !== 'PENDING_APPROVAL') {
    const request = (await api.get(path + '/approvals')).find(row => row.status === 'PENDING');
    if (!request) throw new Error('Pending request missing for ' + quote.name);
    const reject = target === 'REJECTED';
    await api.post(base + '/approvals/' + request.id + (reject ? '/reject' : '/approve'), {
      comments: reject ? 'Review the proposed quantities.' : 'Commercial terms reviewed.',
    });
    quote = await api.get(path);
  }
  if (quote.status === 'APPROVED' && ['SENT', 'ACCEPTED', 'EXPIRED'].includes(target)) {
    quote = await api.post(path + '/send');
  }
  if (quote.status === 'SENT' && ['ACCEPTED', 'EXPIRED'].includes(target)) {
    await api.post(path + (target === 'ACCEPTED' ? '/accept' : '/expire'));
  }
  return api.get(path);
}

export async function seedQuotes({ api, manifest, save }) {
  const { accounts, opportunities } = manifest.crm;
  const { products, customers, region } = manifest.catalog;
  const items = products?.filter(p => !p.bundle);
  if (!customers?.length || !items || items.length < 3 || !accounts?.length || !opportunities?.length) {
    throw new Error('Seed CRM and catalog before quotes');
  }
  const existing = new Map();
  for (let page = 0; ; page++) {
    const result = await api.get(base + '?sort=id,asc&size=100&page=' + page);
    for (const row of result.content) {
      if (row.notes === marker) existing.set(row.name, row);
    }
    if (result.last || !result.content.length || page + 1 >= result.totalPages) break;
  }

  const { quotes, approvals } = manifest.quotes = { quotes: [], approvals: [] };
  const now = new Date();
  const year = now.getUTCFullYear();
  const month = now.getUTCMonth() + 1;
  for (let i = 0; i < 60; i++) {
    const prefix = 'DEMO-Q-' + String(i + 1).padStart(3, '0') + ' ';
    const target = targets[i % targets.length];
    const round = Math.floor(i / customers.length);
    // Rotate the second round so accepted quotes never repeat a single-deal account.
    // Resume older datasets using their original account order.
    const original = customers[i % customers.length];
    const oldName = prefix + accounts.find(row => row.uuid === original.externalId)?.name;
    const customer = existing.has(oldName) ? original : customers[(i + round) % customers.length];
    const account = accounts.find(row => row.uuid === customer.externalId);
    const deals = opportunities.filter(row => row.organizationId === account?.id);
    const deal = deals[round % deals.length];
    if (!account?.name.startsWith('DEMO-') || !deal?.name.startsWith('DEMO-')) {
      throw new Error('Expected a demo account and opportunity for quote ' + (i + 1));
    }
    const name = prefix + account.name;
    let quote = existing.get(name);
    if (quote && (quote.customerExternalId !== customer.externalId || quote.dealExternalId !== deal.uuid)) {
      throw new Error('Conflicting demo quote ' + name);
    }
    const durationInMonths = 12 * (1 + i % 3);
    quote ??= await api.post(base, {
      name, customerExternalId: customer.externalId, dealExternalId: deal.uuid, region,
      currency: 'USD', durationInMonths, notes: marker,
      startDate: new Date(Date.UTC(year, month, 1)).toISOString().slice(0, 10),
      endDate: new Date(Date.UTC(year, month + durationInMonths, 0)).toISOString().slice(0, 10),
    });
    const path = base + '/' + quote.id;
    const lines = await api.get(path + '/line-items');
    for (let j = 0; j < 3; j++) {
      let product = items[(3 * i + j) % items.length];
      // Contract ingestion requires subscription models. Preserve legacy accepted lines.
      if (target === 'ACCEPTED' && product.productType === 'TRAINING' &&
          !lines.some(line => line.productExternalId === String(product.id))) {
        product = items.find(item => item.productType === 'SAAS_FLAT_RATE');
        if (!product) throw new Error('Seed a subscription product before accepting demo quotes');
      }
      const productExternalId = String(product.id);
      if (lines.some(line => line.productExternalId === productExternalId)) continue;
      lines.push(await api.post(path + '/line-items', {
        productExternalId, productName: product.name, productType: product.productType,
        listPrice: product.listPrice, quantity: 1 + (i + j) % 12, sortOrder: j,
      }));
    }
    quote = await advanceDemoQuote(api, await api.get(path), target);
    const history = await api.get(path + '/approvals');
    if (quote.status !== target && !(target === 'REJECTED' && quote.approvalState === 'REJECTED')) {
      throw new Error(name + ' expected ' + target + ', got ' + quote.status);
    }
    approvals.push(...history);
    quotes.push({
      id: quote.id, uuid: quote.uuid, name, status: quote.status, approvalState: quote.approvalState,
      totalAmount: quote.totalAmount, lineCount: lines.length,
    });
    save();
  }
}
