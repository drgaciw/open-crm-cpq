import assert from 'node:assert/strict';
import { ApiCallError } from '../../lib/api.mjs';
import { goto } from '../../lib/browser.mjs';
import { withNativeDialog } from '../../lib/dialogs.mjs';
import { blocked, runCheck } from '../../lib/health.mjs';
import { ensure } from '../fixtures.mjs';
import { expectApiStatus, expectChip, openLead } from '../workflows/lead-lifecycle.mjs';
import { canSeedWon, expectApiStage, expectWinRefused, openDeal, WON_NEEDS_ACCEPTED_QUOTE } from '../workflows/deal-lifecycle.mjs';
import { draftWithLine, verifyFixedPrice } from '../workflows/quote-lifecycle.mjs';

export function verifyConvertedOpportunity(lead, results) {
  const matches = results.filter(row => row.name === lead.title);
  assert.equal(matches.length, 1, 'Expected exactly one Opportunity after conversion retry');
  const [deal] = matches;
  assert.equal(deal.id, lead.convertedDealId);
  assert.equal(deal.organizationId, lead.organizationId);
  assert.equal(deal.primaryContactId, lead.contactId);
  assert.equal(Number(deal.amount), Number(lead.estimatedValue));
  return deal;
}

export default {
  id: 'lead-to-won',
  backend: 'crm',
  async run(ctx) {
    const { page, api } = ctx;
    await runCheck(ctx, 'lead-to-won.convert-accept-reconcile', async () => {
      if (!canSeedWon(ctx)) throw blocked(WON_NEEDS_ACCEPTED_QUOTE);
      const org = await ensure(ctx, 'organization');
      const contact = await ensure(ctx, 'contact', { organizationId: org.id });
      const control = await ensure(ctx, 'deal');
      const lead = await ensure(ctx, 'lead', { organizationId: org.id, contactId: contact.id, estimatedValue: 50 });
      const click = name => page.getByRole('button', { name, exact: true }).first().click();
      await openLead(page, lead, 'NEW');
      await click('Mark Contacted');
      await expectChip(page, 'CONTACTED');
      await click('Qualify');
      await expectChip(page, 'QUALIFIED');
      await withNativeDialog(page, { type: 'confirm', message: /convert/i }, () => click('Convert to Deal'));
      const converted = await expectApiStatus(api, lead.id, 'CONVERTED');
      const id = converted.convertedDealId;
      assert.ok(id);
      api.track('deal', id, `/api/v1/deals/${id}`);
      await page.waitForURL(url => url.pathname === `/deals/${id}`);
      await assert.rejects(api.post(`/api/v1/leads/${lead.id}/convert`, {}), error =>
        error instanceof ApiCallError && error.status >= 400 && error.status < 500 &&
        error.body.includes('INVALID_STATE_TRANSITION'));
      const reread = await expectApiStatus(api, lead.id, 'CONVERTED');
      assert.equal(reread.convertedDealId, id);
      assert.equal(reread.organizationId, org.id);
      assert.equal(reread.contactId, contact.id);
      const results = await api.get(`/api/v1/deals/search?q=${encodeURIComponent(lead.title)}`);
      const deal = verifyConvertedOpportunity(reread, results);
      assert.ok(deal.uuid);
      await openDeal(page, deal, 'PROSPECTING');
      await withNativeDialog(page, { type: 'confirm', message: /won/i }, () => click('Won'));
      const refusal = await expectWinRefused(page, api, id, 'PROSPECTING');
      assert.match(refusal, /OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE/);

      // Use the isolated review API. Separate approver sessions are covered by the approvals suite.
      const { quote } = await draftWithLine(ctx, { dealExternalId: deal.uuid });
      const path = `/api/v1/quotes/${quote.id}`;
      for (const [step, status] of [['calculate', 'DRAFT'], ['submit', 'IN_REVIEW'],
        ['approve', 'APPROVED'], ['send', 'SENT'], ['accept', 'ACCEPTED']]) {
        await api.post(`${path}/${step}`);
        const saved = await api.get(path);
        assert.equal(saved.dealExternalId, deal.uuid);
        assert.equal(saved.status, status);
        verifyFixedPrice(saved, 2);
        if (step !== 'accept') assert.equal((await api.get(`/api/v1/deals/${id}`)).stage, 'PROSPECTING');
      }
      await expectApiStage(api, id, 'WON');
      await openDeal(page, deal, 'WON');
      await goto(page, '/deals/kanban');
      const column = page.locator('.kanban-column').filter({ has: page.locator('.column-title', { hasText: /^\s*Won\s*$/i }) });
      const cards = page.locator('mat-card.deal-card').filter({ has: page.getByText(deal.name, { exact: true }) });
      await column.locator(cards).waitFor({ state: 'visible' });
      assert.equal(await cards.count(), 1);
      const unchanged = await api.get(`/api/v1/deals/${control.id}`);
      assert.equal(unchanged.stage, control.stage);
      assert.equal(unchanged.amount, control.amount);
      return `Lead ${lead.id} → Opportunity ${id} → USD 50 quote ${quote.id} accepted → WON. Control ${control.id} unchanged.`;
    });
  },
};
