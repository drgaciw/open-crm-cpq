import test from 'node:test';
import assert from 'node:assert/strict';
import { ensurePendingApprovals } from './approvals-inbox.mjs';

test('approval UAT can decide only this run’s quotes, even when the inbox already has rows', async () => {
  const api = {
    ledger: [{ type: 'quote', id: 102 }, { type: 'product', id: 101 }],
    async get(path) {
      if (path.startsWith('/api/v1/quotes/approvals/')) {
        return [101, 102, 103].map(id => ({ id, quoteId: String(id), status: 'PENDING' }));
      }
      return { id: Number(path.split('/').at(-1)) };
    },
  };
  assert.equal(await ensurePendingApprovals({ api }), 1);
});
