import assert from 'node:assert/strict';
import test from 'node:test';

test('conversion must preserve a single linked Opportunity, amount and primary contact', async () => {
  const { verifyConvertedOpportunity } = await import('../suites/lead-to-won.mjs');
  const lead = { title: 'UAT-lead-1', convertedDealId: 9, organizationId: 2, contactId: 3, estimatedValue: 50 };
  const deal = { name: lead.title, id: 9, organizationId: 2, primaryContactId: 3, amount: 50 };
  verifyConvertedOpportunity(lead, [deal]);
  assert.throws(() => verifyConvertedOpportunity(lead, []));
  assert.throws(() => verifyConvertedOpportunity(lead, [deal, { ...deal, id: 10 }]));
  for (const change of [{ id: 7 }, { organizationId: 3 }, { primaryContactId: null }, { amount: 0 }]) {
    assert.throws(() => verifyConvertedOpportunity(lead, [{ ...deal, ...change }]));
  }
});
