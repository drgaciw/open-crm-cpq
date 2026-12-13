/** Controlled faults use fresh contexts. None of these observations count as live service proof. */
import assert from 'node:assert/strict';
import { BASE, goto } from '../../lib/browser.mjs';
import { bulkContext, BULK, installBulkMocks, mockBulkResponse } from '../specs/simulator.mjs';
import { openBulk } from './contracts.mjs';

const contexts = [bulkContext(1), bulkContext(2, { customerExternalId: 'CUST-FAIL' })];

async function slowBulk({ page }) {
  await installBulkMocks(page, BASE);
  let posts = 0;
  const { promise, resolve } = Promise.withResolvers();
  await page.route('**' + BULK.endpoint, async (route) => {
    posts++;
    await promise;
    const body = mockBulkResponse(contexts);
    body.results[0].approvalState = 'FUTURE_TIER';
    delete body.results[0].financialMetrics;
    await route.fulfill({ json: body });
  });
  await openBulk(page, contexts);
  const button = page.getByTestId(BULK.testIds.simulate);
  try {
    await Promise.all([
      page.waitForRequest('**' + BULK.endpoint),
      button.evaluate((element) => {
        element.click();
        element.click();
      }),
    ]);
    assert.ok(await button.isDisabled());
  } finally {
    resolve();
  }
  const rows = page.getByTestId(BULK.testIds.viewport).locator('tr');
  await rows
    .nth(0)
    .filter({ hasText: /Success/ })
    .filter({ hasText: 'FUTURE_TIER' })
    .waitFor();
  await rows
    .nth(1)
    .filter({ hasText: /Failed/ })
    .waitFor();
  assert.ok(await button.isEnabled());
  assert.equal(posts, 1);
}

async function timeoutRetry({ page }) {
  const calls = await installBulkMocks(page, BASE);
  await openBulk(page, contexts);
  await page.route('**' + BULK.endpoint, (route) => route.abort('timedout'), { times: 1 });
  const button = page.getByTestId(BULK.testIds.simulate);
  const error = page.getByTestId(BULK.testIds.requestError);
  await button.click();
  await error.filter({ hasText: /network error/i }).waitFor();
  calls.bulkStatus = 503;
  await button.click();
  await error.filter({ hasText: /HTTP 503/ }).waitFor();
  calls.bulkStatus = 200;
  await button.click();
  await page.getByTestId(BULK.testIds.summary).waitFor();
  assert.equal(await error.count(), 0);
}

async function interrupted({ page }) {
  await installBulkMocks(page, BASE);
  await openBulk(page, contexts);
  const release = Promise.withResolvers();
  await page.route('**' + BULK.endpoint, async (route) => {
    await release.promise;
    await route.fulfill({ json: mockBulkResponse(contexts) });
  });
  try {
    await Promise.all([page.waitForRequest('**' + BULK.endpoint), page.getByTestId(BULK.testIds.simulate).click()]);
    await page.goto(BASE + '/organizations');
  } finally {
    release.resolve();
  }
  await page.getByText('No accounts yet', { exact: true }).first().waitFor();
  assert.equal(await page.getByTestId(BULK.testIds.summary).count(), 0);
}

async function failedSave({ page }) {
  await installBulkMocks(page, BASE);
  await page.route('**/api/v1/quotes/51', (route) => {
    if (route.request().method() === 'PUT') {
      return route.fulfill({ status: 503, json: { success: false, message: 'Unavailable' } });
    }
    return route.fulfill({
      json: {
        id: 51,
        status: 'DRAFT',
        name: 'UAT-51',
        currency: 'USD',
        durationInMonths: 12,
        dealType: 'NEW',
        customerExternalId: 'SYNTHETIC',
        version: 1,
      },
    });
  });
  await goto(page, '/quotes/51');
  const header = page.locator('cpq-quote-header-edit');
  const button = (name) => header.getByRole('button', { name, exact: true });
  await button('Edit').click();
  const field = header.locator('[formControlName="name"]');
  await field.fill('UAT-unsaved');
  await button('Save').click();
  await header.getByRole('alert').waitFor();
  assert.equal(await field.inputValue(), 'UAT-unsaved');
  assert.ok(await button('Save').isEnabled());
}

async function loginRedirect({ page, preflight }) {
  const login = '/oauth2/authorization/uat';
  // In the live run, establish a real successful read before simulating session loss.
  if (preflight.crm?.state === 'up') {
    const [response] = await Promise.all([
      page.waitForResponse((r) => new URL(r.url()).pathname === '/api/v1/organizations'),
      page.goto(BASE + '/organizations'),
    ]);
    assert.equal(response.status(), 200);
  } else {
    await installBulkMocks(page, BASE);
  }
  await page.route('**/api/v1/organizations*', (route) =>
    route.fulfill({
      status: 401,
      headers: { 'X-OpenCRM-Login': login },
      json: { success: false },
    }),
  );
  await page.route(BASE + login, (route) => route.fulfill({ contentType: 'text/html', body: 'UAT sign in' }));
  await page.goto(BASE + '/organizations');
  await page.waitForURL(BASE + login);
  await page.getByText('UAT sign in').waitFor();
}

export const resilience = [
  ['slow-duplicate-bulk', '', slowBulk],
  ['timeout-unavailable-retry', '', timeoutRetry],
  ['interrupted-empty', '', interrupted],
  ['failed-save', '', failedSave],
  ['expired-session-redirect', '', loginRedirect],
];
