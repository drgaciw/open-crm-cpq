import test from 'node:test';
import assert from 'node:assert/strict';
import { seedQuotes } from './quotes.mjs';

test('demo quotes resume interrupted writes, retain foreign rows and replay without mutations', async () => {
  const accounts = Array.from({ length: 30 }, (_, id) => ({ id, uuid: 'a' + id, name: 'DEMO-Account-' + id }));
  const manifest = {
    crm: {
      accounts,
      opportunities: Array.from({ length: 55 }, (_, i) => ({
        uuid: 'o' + i, organizationId: i % 30, name: 'DEMO-Opportunity-' + i,
      })),
    },
    catalog: {
      products: ['SAAS_FLAT_RATE', 'SAAS_SEAT_NAMED', 'SUPPORT_PREMIUM', 'TRAINING', 'ADD_ON_STORAGE']
        .map((productType, id) => ({ id: id + 1, productType, name: 'DEMO-Product-' + id, listPrice: 45 })),
      customers: accounts.map(account => ({ externalId: account.uuid })),
    },
    quotes: {},
  };
  const rows = [{ id: 1, name: 'DEMO-Quote-001', status: 'DRAFT' }];
  const approvals = [];
  let writes = 0;
  let interrupt = true;
  const api = {
    async get(path) {
      if (path.includes('?')) return { content: structuredClone(rows), totalPages: 1 };
      const [, id, child] = path.match(/^\/api\/v1\/quotes\/(\d+)(?:\/(.*))?$/);
      const row = rows[id - 1];
      if (child === 'line-items') return structuredClone(row.lineItems);
      if (child === 'approvals') return structuredClone(approvals.filter(a => a.quoteId === row.id));
      return structuredClone(row);
    },
    async post(path, body) {
      writes++;
      if (path === '/api/v1/quotes') {
        const opportunity = manifest.crm.opportunities.find(row => row.uuid === body.dealExternalId);
        assert.equal(body.customerExternalId, accounts[opportunity.organizationId].uuid);
        rows.push({ ...body, id: rows.length + 1, status: 'DRAFT', lineItems: [], version: 0 });
        return structuredClone(rows.at(-1));
      }
      const [, decision, id, action] = path.match(/^\/api\/v1\/quotes\/(approvals\/)?(\d+)\/(.+)$/);
      if (decision) {
        const request = approvals[id - 1];
        request.status = action === 'approve' ? 'APPROVED' : 'REJECTED';
        const quote = rows[request.quoteId - 1];
        quote.approvalState = request.status;
        quote.status = action === 'approve' ? 'APPROVED' : 'DRAFT';
        return structuredClone(request);
      }
      const quote = rows[id - 1];
      if (action === 'approvals') {
        assert.deepEqual(body, { expectedVersion: quote.version });
        quote.status = 'PENDING_APPROVAL';
        approvals.push({ id: approvals.length + 1, quoteId: quote.id, status: 'PENDING' });
        return structuredClone(approvals.at(-1));
      }
      quote.version++;
      if (action === 'line-items') {
        quote.lineItems.push(body);
        if (interrupt) {
          interrupt = false;
          throw new Error('lost response');
        }
        return body;
      }
      if (action === 'calculate') {
        assert.equal(quote.lineItems.length, 3);
        quote.commercialDependencyDigest = 'priced';
        quote.totalAmount = 135;
      } else {
        quote.status = { cancel: 'CANCELLED', send: 'SENT', accept: 'ACCEPTED', expire: 'EXPIRED' }[action];
        assert.ok(quote.status, action);
      }
      return structuredClone(quote);
    },
  };
  const ctx = { api, manifest, save() {} };
  await assert.rejects(seedQuotes(ctx), /lost response/);
  manifest.quotes = {};
  await seedQuotes(ctx);
  assert.deepEqual(rows[0], { id: 1, name: 'DEMO-Quote-001', status: 'DRAFT' });
  assert.equal(rows.length, 61);
  assert.equal(rows.slice(1).flatMap(row => row.lineItems).length, 180);
  assert.ok(approvals.filter(a => a.status === 'PENDING').length >= 15);
  assert.ok(approvals.some(a => a.status === 'REJECTED'));
  const accepted = rows.filter(row => row.status === 'ACCEPTED');
  assert.equal(accepted.length, 6);
  assert.equal(new Set(accepted.map(row => row.dealExternalId)).size, 6);
  assert.ok(accepted.every(row => row.lineItems.every(line => line.productType !== 'TRAINING')));
  for (const row of accepted) {
    const start = new Date(row.startDate);
    const end = new Date(row.endDate);
    assert.ok(Number.isFinite(start.getTime()));
    start.setUTCMonth(start.getUTCMonth() + row.durationInMonths);
    assert.equal(end.getTime() + 86400000, start.getTime());
  }
  // Older datasets contain a training line and reused the first round's account order.
  const legacy = accepted.at(-1);
  legacy.name = 'DEMO-Q-058 ' + accounts[27].name;
  legacy.customerExternalId = accounts[27].uuid;
  legacy.dealExternalId = 'o27';
  legacy.lineItems[2] = { productExternalId: '4', productType: 'TRAINING' };
  const before = writes;
  manifest.quotes = {};
  await seedQuotes(ctx);
  assert.equal(writes, before);
});
