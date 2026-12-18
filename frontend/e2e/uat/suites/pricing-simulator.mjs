/**
 * Pricing simulator suite: lightweight live verification of `/pricing/simulator`.
 *
 * Covers:
 *  - Shell / heading / subtitle / More-menu navigation / Pricing context & Result cards
 *  - Single vs Bulk mode tab switching and rendered controls
 *  - Live single-context pricing execution through the UI using a run-isolated tracked
 *    pricing customer (against both Simulate -> `/api/v1/pricing/simulate` and
 *    Audited execute -> `/api/v1/pricing/execute`), verifying numeric pricing output
 *    with zero console / HTTP 5xx errors.
 */
import { goto } from '../../lib/browser.mjs';
import { runCheck, waitUntil } from '../../lib/health.mjs';
import { scopeLocator, fillField } from '../../lib/fields.mjs';
import { squash } from '../lib/suite-helpers.mjs';
import { ensure, uniqueName } from '../fixtures.mjs';
import { page as simulatorSpec, BULK } from '../specs/simulator.mjs';
import { runShell, selectTab } from '../runners/shell.mjs';

const SIMULATE_API = '/api/v1/pricing/simulate';
const EXECUTE_API = '/api/v1/pricing/execute';
const PRICE_BOOKS_API = '/api/v1/price-books';

/**
 * Derive a shell spec matching the real `SimulatorPageComponent` (including `Line type`
 * and `backend: 'pricing'`) without mutating `specs/simulator.mjs`.
 */
export function buildSimulatorShellSpec(baseSpec = simulatorSpec) {
  return {
    ...baseSpec,
    id: 'pricing-simulator',
    backend: 'pricing',
    cards: (baseSpec.cards ?? []).map((card) =>
      card.title === 'Pricing context' && !card.labels.includes('Line type')
        ? { ...card, labels: [...card.labels, 'Line type'] }
        : { ...card, labels: [...(card.labels ?? [])] },
    ),
  };
}

/**
 * Build deterministic single-context inputs using a run-isolated tracked customer.
 * Uses the seeded `DEMO-NA` / `DEMO-SKU-002` book (read-only) when present so both
 * `Simulate` and `Audited execute` run without requiring a price override; falls back
 * to `North America` + `listPriceOverride` on an unseeded database.
 */
export function selectSimulatorInputs({
  customerExternalId,
  hasDemoBook,
  fallbackSku = 'UAT-SIM-SKU',
}) {
  if (hasDemoBook) {
    return {
      customerExternalId,
      productExternalId: 'DEMO-SKU-002',
      region: 'DEMO-NA',
      currency: 'USD',
      quantity: 5,
      durationInMonths: 12,
      subscriptionType: 'NEW',
      listPriceOverride: null,
    };
  }
  return {
    customerExternalId,
    productExternalId: fallbackSku,
    region: 'North America',
    currency: 'USD',
    quantity: 5,
    durationInMonths: 12,
    subscriptionType: 'NEW',
    listPriceOverride: '50',
  };
}

/**
 * Parse a formatted currency string (`$150.00`, `€1,234.56`, `-$25.50`) into a finite number,
 * returning `null` for blanks or placeholders (`—`, `-`, `N/A`).
 */
export function parseCurrencyAmount(text) {
  const cleaned = squash(text);
  if (!cleaned) return null;
  const match = cleaned.match(/^(-)?\s*[^\d.,-]*([\d,]+(?:\.\d+)?)$/);
  if (!match) return null;
  const value = Number((match[1] ?? '') + match[2].replace(/,/g, ''));
  return Number.isFinite(value) ? value : null;
}

/**
 * Validate rendered Single pricing output from the Result card.
 */
export function validatePricingOutput({
  statusText,
  mode,
  netText,
  arrText,
  marginText,
  lineCells,
  expectedProductSku,
  expectedQty,
}) {
  const problems = [];
  const normalizedStatus = squash(statusText);
  const expectedPrefix = mode === 'execute' ? 'Audited execute OK' : 'Simulation OK';
  if (!normalizedStatus.includes(expectedPrefix)) {
    problems.push(`status "${normalizedStatus}" missing "${expectedPrefix}"`);
  }

  const net = parseCurrencyAmount(netText);
  if (net === null || net < 0) problems.push(`Net "${netText}" is not a valid currency amount`);

  const arr = parseCurrencyAmount(arrText);
  if (arr === null || arr < 0) problems.push(`ARR "${arrText}" is not a valid currency amount`);

  const normalizedMargin = squash(marginText);
  if (!/^(-?\d+(?:\.\d+)?|-)\s*%$/.test(normalizedMargin)) {
    problems.push(`Margin "${marginText}" is not formatted as a percentage`);
  }

  if (!Array.isArray(lineCells) || lineCells.length < 5) {
    problems.push(`expected 5 line-table cells, saw ${lineCells?.length ?? 0}`);
  } else {
    const [sku, qty, listPrice, unitPrice, finalPrice] = lineCells.map(squash);
    if (sku !== expectedProductSku) problems.push(`line product "${sku}", expected "${expectedProductSku}"`);
    if (Number(qty) !== Number(expectedQty)) problems.push(`line qty "${qty}", expected "${expectedQty}"`);
    for (const [label, raw] of [['List', listPrice], ['Unit', unitPrice], ['Final', finalPrice]]) {
      const parsed = parseCurrencyAmount(raw);
      if (parsed === null || parsed < 0) problems.push(`line ${label} "${raw}" is not a valid currency amount`);
    }
  }

  return {
    ok: problems.length === 0,
    problems,
    summary: `${normalizedStatus} | Net ${squash(netText)} · ARR ${squash(arrText)} · Margin ${normalizedMargin}`,
  };
}

const formField = (label) => simulatorSpec.forms[0].fields.find((f) => f.label === label);

async function readMetric(resultCard, page, label) {
  const metric = resultCard
    .locator('.metric')
    .filter({ has: page.locator('.metric-label', { hasText: new RegExp(`^${label}$`) }) })
    .first();
  await metric.locator('.metric-value').waitFor({ state: 'visible' });
  return squash(await metric.locator('.metric-value').innerText());
}

async function fillSingleContext(page, inputs) {
  const scope = scopeLocator(page, simulatorSpec.forms[0].scope);
  await scope.waitFor({ state: 'visible' });
  // Filling Customer external ID first marks the form dirty so loadSimulatorExample cannot overwrite our values.
  await fillField(page, scope, formField('Customer external ID'), inputs.customerExternalId);
  await fillField(page, scope, formField('Product external ID'), inputs.productExternalId);
  await fillField(page, scope, formField('Quantity'), inputs.quantity);
  await fillField(page, scope, formField('List price override'), inputs.listPriceOverride ?? '');
  await fillField(page, scope, formField('Region'), inputs.region);
  await fillField(page, scope, formField('Currency'), inputs.currency);
  await fillField(page, scope, formField('Term (months)'), inputs.durationInMonths);
  await fillField(page, scope, formField('Subscription type'), 'New');
}

async function runAndVerifySingleAction(page, { mode, endpoint, testId, inputs }) {
  const resultCard = scopeLocator(page, { kind: 'card', title: 'Result' });
  const button = page.getByTestId(testId);
  await waitUntil(() => button.isEnabled(), (enabled) => enabled === true, {
    describe: () => `${testId} stayed disabled after filling valid Single context`,
  });

  const [response] = await Promise.all([
    page.waitForResponse(
      (r) => new URL(r.url()).pathname === endpoint && r.request().method() === 'POST',
      { timeout: 15000 },
    ),
    button.click(),
  ]);
  if (!response.ok()) {
    const body = await response.text().catch(() => '');
    throw new Error(`POST ${endpoint} returned HTTP ${response.status()}: ${body.slice(0, 200)}`);
  }

  const statusBanner = resultCard.locator('.success-banner[role="status"]');
  await statusBanner.waitFor({ state: 'visible', timeout: 10000 });
  const statusText = squash(await statusBanner.innerText()).replace(/^check_circle\s*/, '');
  const netText = await readMetric(resultCard, page, 'Net');
  const arrText = await readMetric(resultCard, page, 'ARR');
  const marginText = await readMetric(resultCard, page, 'Margin');

  const table = resultCard.locator('.line-table');
  await table.waitFor({ state: 'visible' });
  const lineCells = (await table.locator('tbody tr').first().locator('td').allInnerTexts()).map(squash);

  const check = validatePricingOutput({
    statusText,
    mode,
    netText,
    arrText,
    marginText,
    lineCells,
    expectedProductSku: inputs.productExternalId,
    expectedQty: inputs.quantity,
  });
  if (!check.ok) throw new Error(check.problems.join('; '));
  return check.summary;
}

export default {
  id: 'pricing-simulator',
  backend: 'pricing',

  async run(ctx) {
    const { page, api, runId } = ctx;
    const shellSpec = buildSimulatorShellSpec(simulatorSpec);

    await runShell(ctx, shellSpec);

    await runCheck(ctx, 'pricing-simulator.tabs.single-and-bulk', async () => {
      await goto(page, shellSpec.path);
      await page.getByRole('heading', { level: 1, name: shellSpec.heading, exact: true }).waitFor({ state: 'visible' });

      // Single tab is active by default with Simulate / Audited execute header buttons and context form.
      await page.getByTestId('simulator-simulate').waitFor({ state: 'visible' });
      await page.getByTestId('simulator-audited-execute').waitFor({ state: 'visible' });
      await scopeLocator(page, simulatorSpec.forms[0].scope).waitFor({ state: 'visible' });

      // Switch to Bulk tab: header single actions hide and bulk inputs render cleanly.
      await selectTab(page, 'Bulk');
      await page.getByTestId('bulk-simulator').waitFor({ state: 'visible' });
      await page.getByTestId(BULK.testIds.input).waitFor({ state: 'visible' });
      await page.getByTestId(BULK.testIds.simulate).waitFor({ state: 'visible' });
      await page.getByTestId('bulk-load-sample').waitFor({ state: 'visible' });
      await waitUntil(
        () => page.getByTestId('simulator-simulate').count(),
        (n) => n === 0,
        { describe: () => 'Single header actions stayed mounted on Bulk tab' },
      );

      // Switch back to Single tab: Single form and actions restore cleanly.
      await selectTab(page, 'Single');
      await page.getByTestId('simulator-simulate').waitFor({ state: 'visible' });
      await scopeLocator(page, simulatorSpec.forms[0].scope).waitFor({ state: 'visible' });
      return 'Single -> Bulk -> Single tab controls verified';
    });

    // Seed a run-isolated pricing customer (tracked & automatically torn down) and detect seeded DEMO-NA book.
    const customer = await ensure(ctx, 'pricingCustomer', {
      name: uniqueName(runId, 'sim-customer'),
      segment: 'SMB',
      region: 'NA',
    });
    const demoBooks = await api.get(`${PRICE_BOOKS_API}?region=DEMO-NA&size=1`).catch(() => null);
    const hasDemoBook = Boolean(
      (demoBooks?.content ?? []).some((b) => b.region === 'DEMO-NA' && b.currency === 'USD'),
    );
    const inputs = selectSimulatorInputs({
      customerExternalId: customer.externalId,
      hasDemoBook,
      fallbackSku: uniqueName(runId, 'sim-sku'),
    });

    await runCheck(ctx, 'pricing-simulator.single.simulate-live', async () => {
      await goto(page, shellSpec.path);
      await fillSingleContext(page, inputs);
      return runAndVerifySingleAction(page, {
        mode: 'simulate',
        endpoint: SIMULATE_API,
        testId: 'simulator-simulate',
        inputs,
      });
    });

    await runCheck(ctx, 'pricing-simulator.single.execute-live', async () => {
      await goto(page, shellSpec.path);
      await fillSingleContext(page, inputs);
      return runAndVerifySingleAction(page, {
        mode: 'execute',
        endpoint: EXECUTE_API,
        testId: 'simulator-audited-execute',
        inputs,
      });
    });
  },
};
