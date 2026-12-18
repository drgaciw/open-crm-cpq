/**
 * Browser acceptance for the read-only rule library. Run against the Angular app
 * with UAT_BASE_URL=... node e2e/uat-rule-library.mjs. All API traffic is mocked.
 */
import assert from 'node:assert/strict';
import { BASE, launch } from './lib/browser.mjs';

const active = {
  id: 1,
  name: 'Core Pricing Rules',
  status: 'ACTIVE',
  engineType: 'DROOLS',
  effectiveDate: '2026-01-01',
  rulesInSet: 11,
  activeRulesInSet: 10,
  readyRulesInSet: 7,
};
const draft = {
  id: 2,
  name: 'Empty Draft',
  status: 'DRAFT',
  rulesInSet: 0,
  activeRulesInSet: 0,
  readyRulesInSet: 0,
};
const rule = {
  id: 1,
  name: 'Named Seat Volume Discount',
  status: 'ACTIVE',
  ruleType: 'PRICING',
  ruleSetId: active.id,
  ruleSetName: active.name,
  rulesInSet: 11,
  activeRulesInSet: 10,
  readyRulesInSet: 7,
  readiness: 'NOT_READY',
  readinessReason: 'Line pricing is off (opencrm.pricing.line-rules.enabled=false).',
  stage: 'LINE',
  owner: 'Pricing Operations',
  applicability: ['SAAS_SEAT_NAMED'],
  eligibleQuoteTypes: ['NEW', 'RENEWAL', 'AMENDMENT', 'EXPANSION'],
  effectiveDate: active.effectiveDate,
  summaryReviewed: true,
  reviewedSummary: 'Named-seat quantity tiers, minimum 12-month term.',
  tierEffects: ['Quantity 500–999: 12% discount', 'Quantity 1000 or more: 18% discount'],
};
const asPage = (content) => ({
  content,
  number: 0,
  size: 20,
  totalElements: content.length,
  totalPages: content.length ? 1 : 0,
});
const { browser, page } = await launch({ contextOptions: { serviceWorkers: 'block' } });
const writes = [];
const errors = [];
const queries = [];
page.on('pageerror', (error) => errors.push(error.message));
try {
  await page.route('**/api/**', async (route) => {
    const request = route.request();
    const { pathname, searchParams } = new URL(request.url());
    if (request.method() !== 'GET') {
      writes.push(pathname);
      return route.fulfill({ status: 405 });
    }
    let data = [];
    if (pathname === '/api/v1/rules/library') {
      const filters = Object.fromEntries(searchParams);
      queries.push(filters);
      const match =
        (!filters.ruleSetId || filters.ruleSetId === '1') &&
        (!filters.effectiveDate || filters.effectiveDate >= rule.effectiveDate) &&
        (!filters.q || [rule.name, ...rule.tierEffects].some((text) => text.includes(filters.q)));
      data = { ...asPage(match ? [rule] : []), distinctRuleSetCount: match ? 1 : 0 };
    } else if (pathname === '/api/v1/rule-sets') data = asPage([active, draft]);
    else if (pathname === '/api/v1/rule-sets/1') data = active;
    else if (pathname === '/api/v1/rules/by-rule-set/1') data = asPage([rule]);
    return route.fulfill({ json: { success: true, data, timestamp: new Date().toISOString() } });
  });
  await page.goto(BASE + '/rule-sets');
  const byRole = (role, name) => page.getByRole(role, { name, exact: true });
  const search = page.getByLabel('Search pricing rules');
  const fill = async (field, value, key) => {
    const request = page.waitForResponse((r) => new URL(r.url()).searchParams.get(key) === value);
    await field.fill(value);
    await request;
  };
  await fill(search, '500', 'q');
  await fill(page.getByLabel('Owner'), 'Pricing Operations', 'owner');
  await fill(page.getByLabel('Applicability'), 'SAAS_SEAT_NAMED', 'applicability');
  await fill(page.getByLabel('Effective on'), '2025-12-31', 'effectiveDate');
  await page.getByText('No matching pricing rules').waitFor();
  await fill(page.getByLabel('Effective on'), '2026-01-01', 'effectiveDate');
  await page.getByLabel('Filter by readiness').click();
  await Promise.all([
    page.waitForResponse((r) => new URL(r.url()).searchParams.get('readiness') === 'NOT_READY'),
    byRole('option', 'Not ready').click(),
  ]);
  assert.deepEqual(queries.at(-1), {
    q: '500',
    owner: rule.owner,
    applicability: rule.applicability[0],
    effectiveDate: rule.effectiveDate,
    readiness: 'NOT_READY',
    page: '0',
    size: '20',
  });
  console.log('PASS Combined search, scope, owner, date and runtime readiness filters');
  await page.getByText(rule.name, { exact: true }).click();
  const dialog = page.getByRole('dialog');
  await dialog.waitFor();
  const text = await dialog.innerText();
  for (const expected of [
    rule.readinessReason,
    rule.owner,
    rule.applicability[0],
    rule.effectiveDate,
    ...rule.eligibleQuoteTypes,
    ...rule.tierEffects,
  ])
    assert.ok(text.includes(expected), expected);
  await byRole('button', 'Close').click();
  console.log('PASS Named Seat tier inspection with runtime blocker');
  const sets = byRole('tab', 'Rule sets');
  await sets.click();
  const draftLink = page.getByRole('link', { name: /Empty Draft/ });
  assert.match(await draftLink.innerText(), /0 total · 0 active · 0 ready/);
  await draftLink.press('Enter');
  await page.waitForURL('**/rule-sets?ruleSetId=2');
  await page.getByText('No matching pricing rules').waitFor();
  assert.equal(queries.at(-1).ruleSetId, '2');
  await byRole('button', 'Clear').click();
  await page.waitForURL('**/rule-sets');
  await page.getByText(rule.name, { exact: true }).waitFor();
  assert.ok(!queries.at(-1).ruleSetId);
  console.log('PASS Keyboard navigation to empty draft, then clear filter');
  await sets.click();
  await page.getByText(active.name, { exact: true }).click();
  await page.waitForURL('**/rule-sets/1');
  await page.getByRole('button', { name: /Back to rule sets/ }).click();
  await page.waitForURL('**/rule-sets?tab=sets');
  await page.getByRole('tab', { name: 'Rule sets', exact: true, selected: true }).waitFor();
  await page.getByText(active.name, { exact: true }).click();
  await page.waitForURL('**/rule-sets/1');
  await byRole('link', '11 total · 10 active · 7 ready').click();
  await page.waitForURL('**/rule-sets?ruleSetId=1');
  await page.reload();
  await page.getByText(rule.name, { exact: true }).waitFor();
  assert.equal(queries.at(-1).ruleSetId, '1');
  assert.deepEqual(writes, []);
  assert.deepEqual(errors, []);
  console.log('PASS Rule set detail links, filtered reload and zero API writes');
} finally {
  await browser.close();
}
