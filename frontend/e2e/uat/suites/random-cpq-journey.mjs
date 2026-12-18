/**
 * Randomized CPQ end-to-end journey suite:
 *  1. `random-cpq.catalog-and-bundle-walk` — seeds 2 randomized active products + 1 bundle and
 *     runs a seeded state-machine walk interleaving metadata edits, item add/edit/remove, and
 *     mid-walk reloads, asserting API <-> UI parity and unchanged parent `productId` every step.
 *  2. `random-cpq.crm-to-simulator-to-quote-journey` — cross-service pricing consistency oracle:
 *     Account -> Contact -> Lead -> Convert to Deal -> Advance Deal -> Product + Regional Price
 *     Book + Entry + Pricing Customer -> Pricing Simulator UI -> Quote Calculate UI, asserting
 *     Simulator Net matches Quote totalAmount/netPrice within tolerance.
 *  3. `random-cpq.route-history-viewport-walk` — seeded walk across app routes interleaving
 *     route navigations, browser back/forward history, and desktop (1440x900) / mobile (390x844)
 *     viewport toggles, verifying `app-root` alive, visible heading/landmark, no horizontal
 *     overflow on `/dashboard` at 390px, and zero page/console/HTTP 5xx errors.
 */
import { goto } from '../../lib/browser.mjs';
import { runCheck, defect, blocked, waitUntil } from '../../lib/health.mjs';
import { blockedReason } from '../../lib/preflight.mjs';
import { scopeLocator, controlLocator, fillField } from '../../lib/fields.mjs';
import { confirmMatDialog, withNativeDialog } from '../../lib/dialogs.mjs';
import { settleOverlays, dismissSnackbars } from '../../lib/overlays.mjs';
import { ensure, uniqueName } from '../fixtures.mjs';
import { squash } from '../lib/suite-helpers.mjs';
import {
  randomOrgPayload,
  randomContactPayload,
  randomLeadPayload,
  randomProductPayload,
  randomPriceBookPayload,
  randomPricingCustomerPayload,
  runStateMachineWalk,
} from '../lib/random.mjs';
import { list as bundleListSpec, itemDialog as bundleItemDialogSpec, DISCOUNT_TYPES } from '../specs/product-bundles.mjs';
import { verifyBundleMetadataPersistence, verifyBundleItemPersistence } from './product-bundles.mjs';
import { page as simulatorSpec } from '../specs/simulator.mjs';
import { parseCurrencyAmount } from './pricing-simulator.mjs';
import { STAGES } from '../specs/deals.mjs';
import { openLead, expectApiStatus as expectLeadApiStatus } from '../workflows/lead-lifecycle.mjs';
import { openDeal, expectApiStage as expectDealApiStage } from '../workflows/deal-lifecycle.mjs';
import { openDetail as openQuoteDetail } from '../workflows/quote-lifecycle.mjs';
import { ROUTES } from './jev-page-sanity.mjs';

const SUITE_ID = 'random-cpq-journey';
const BUNDLES_API = '/api/v1/product-bundles';
const PRICE_BOOKS_API = '/api/v1/price-books';
const SIMULATE_API = '/api/v1/pricing/simulate';
const QUOTES_API = '/api/v1/quotes';
const LEADS_API = '/api/v1/leads';

const SIMULATOR_REGIONS = ['NA', 'EMEA', 'APAC', 'LATAM'];
const SIMULATOR_REGION_LABELS = {
  NA: 'North America',
  EMEA: 'EMEA',
  APAC: 'APAC',
  LATAM: 'LATAM',
};
const QUOTE_DURATIONS = [12, 24, 36];

const VIEWPORTS = {
  desktop: { viewport: 'desktop', width: 1440, height: 900 },
  mobile: { viewport: 'mobile', width: 390, height: 844 },
};

const bundleField = (form, label) => form.fields.find((f) => f.label === label);
const simField = (label) => simulatorSpec.forms[0].fields.find((f) => f.label === label);

/**
 * Pure scenario generator producing a coherent cross-service CRM -> CPQ commercial scenario.
 * Guarantees `pricingCustomer.region === priceBook.region` (selected from simulator-supported
 * regions), `currency === 'USD'`, valid `listPrice`, `quantity` in `2..10`, and `dealAdvances` in `1..3`.
 *
 * @param {ReturnType<import('../lib/random.mjs').createRng>} rng
 * @param {string} runId
 */
export function buildCommercialScenario(rng, runId) {
  const region = rng.pick(SIMULATOR_REGIONS);
  const org = randomOrgPayload(rng, runId);
  const contact = randomContactPayload(rng, runId);
  const lead = randomLeadPayload(rng, runId);
  const product = randomProductPayload(rng, runId);
  const priceBook = randomPriceBookPayload(rng, runId, {
    region,
    currency: 'USD',
    isDefault: false,
  });
  const pricingCustomer = randomPricingCustomerPayload(rng, runId, {
    region,
  });
  const quantity = rng.int(2, 10);
  const durationInMonths = rng.pick(QUOTE_DURATIONS);
  const dealAdvances = rng.int(1, 3);

  return {
    org,
    contact,
    lead,
    product,
    priceBook,
    pricingCustomer,
    currency: 'USD',
    quantity,
    durationInMonths,
    dealAdvances,
  };
}

/**
 * Cross-service pricing consistency oracle comparing Pricing Simulator Net against Quote Calculate
 * `totalAmount`/`netPrice`. Uses floating-point-safe tolerance comparison.
 *
 * @param {number} simNet
 * @param {number} quoteNet
 * @param {number} [tolerance=0.01]
 * @returns {{ ok: boolean, diff: number, detail: string }}
 */
export function compareSimulatorAndQuoteNet(simNet, quoteNet, tolerance = 0.01) {
  if (typeof simNet !== 'number' || !Number.isFinite(simNet)) {
    return {
      ok: false,
      diff: Number.NaN,
      detail: `invalid simulator net (${String(simNet)}) vs quote net (${String(quoteNet)})`,
    };
  }
  if (typeof quoteNet !== 'number' || !Number.isFinite(quoteNet)) {
    return {
      ok: false,
      diff: Number.NaN,
      detail: `simulator net (${simNet.toFixed(2)}) vs invalid quote net (${String(quoteNet)})`,
    };
  }
  if (typeof tolerance !== 'number' || !Number.isFinite(tolerance) || tolerance < 0) {
    return {
      ok: false,
      diff: Number.NaN,
      detail: `invalid tolerance (${String(tolerance)})`,
    };
  }

  const diff = Math.round(Math.abs(simNet - quoteNet) * 1e6) / 1e6;
  const ok = diff <= tolerance + 1e-9;
  const detail = `simNet=${simNet.toFixed(2)} vs quoteNet=${quoteNet.toFixed(2)} (diff=${diff.toFixed(4)}, tol=${tolerance})`;
  return { ok, diff, detail };
}

/**
 * Plan a deterministic route, history (`back` / `forward`), and viewport (`desktop` / `mobile`)
 * walk sequence. Never mutates `routes`. Guarantees both desktop and mobile viewports are
 * explicitly represented when `steps >= 2`, and includes a mobile `/dashboard` step when
 * `/dashboard` is present and `steps >= 3`.
 *
 * @param {ReturnType<import('../lib/random.mjs').createRng>} rng
 * @param {readonly string[]} routes
 * @param {number} steps
 * @returns {{ step: number, action: 'goto'|'back'|'forward'|'viewport', route: string, viewport: 'desktop'|'mobile', width: number, height: number }[]}
 */
export function planRouteWalk(rng, routes, steps) {
  if (!Array.isArray(routes) || routes.length === 0) {
    throw new Error('planRouteWalk requires a non-empty routes array');
  }
  if (!Number.isInteger(steps) || steps < 0) {
    throw new RangeError(`planRouteWalk requires a non-negative integer steps (got ${steps})`);
  }
  if (steps === 0) return [];

  const plan = [];
  const history = [];
  let cursor = -1;
  let currentViewport = 'desktop';
  const hasDashboard = routes.includes('/dashboard');
  let sawMobile = false;
  let sawDashboardMobile = false;
  let sawBack = false;

  const pickNextRoute = (avoidRoute) => {
    if (routes.length === 1) return routes[0];
    const candidates = routes.filter((r) => r !== avoidRoute);
    return rng.pick(candidates);
  };

  const pushStep = (action, route, vpName) => {
    const vp = VIEWPORTS[vpName];
    currentViewport = vpName;
    if (vpName === 'mobile') sawMobile = true;
    if (route === '/dashboard' && vpName === 'mobile') sawDashboardMobile = true;
    plan.push({
      step: plan.length,
      action,
      route,
      viewport: vp.viewport,
      width: vp.width,
      height: vp.height,
    });
  };

  // Step 0 always navigates to an initial route at desktop viewport.
  const firstRoute = rng.pick(routes);
  history.push(firstRoute);
  cursor = 0;
  pushStep('goto', firstRoute, 'desktop');

  for (let i = 1; i < steps; i++) {
    const remaining = steps - i;
    const currentRoute = history[cursor];

    // Guarantee /dashboard is checked at mobile viewport (390px) when steps >= 3.
    if (hasDashboard && steps >= 3 && !sawDashboardMobile) {
      if (remaining === 2 && currentViewport !== 'mobile' && currentRoute !== '/dashboard') {
        pushStep('viewport', currentRoute, 'mobile');
        continue;
      }
      if (remaining === 1) {
        if (currentRoute === '/dashboard') {
          pushStep('viewport', '/dashboard', 'mobile');
        } else {
          history.splice(cursor + 1);
          history.push('/dashboard');
          cursor = history.length - 1;
          pushStep('goto', '/dashboard', 'mobile');
        }
        continue;
      }
    }

    // Guarantee desktop -> mobile switch is represented when steps >= 2.
    if (!sawMobile && remaining === 1) {
      pushStep('viewport', currentRoute, 'mobile');
      continue;
    }

    const candidates = [
      { value: 'goto', weight: cursor < 1 ? 6 : 4 },
      { value: 'viewport', weight: sawMobile ? 2 : 3 },
    ];
    if (cursor > 0) {
      candidates.push({ value: 'back', weight: sawBack ? 2 : 3 });
    }
    if (cursor < history.length - 1) {
      candidates.push({ value: 'forward', weight: 3 });
    }

    const action = rng.weighted(candidates);
    if (action === 'goto') {
      const nextRoute = pickNextRoute(currentRoute);
      history.splice(cursor + 1);
      history.push(nextRoute);
      cursor = history.length - 1;
      pushStep('goto', nextRoute, currentViewport);
    } else if (action === 'back') {
      cursor -= 1;
      sawBack = true;
      pushStep('back', history[cursor], currentViewport);
    } else if (action === 'forward') {
      cursor += 1;
      pushStep('forward', history[cursor], currentViewport);
    } else {
      const nextVp = currentViewport === 'desktop' ? 'mobile' : 'desktop';
      pushStep('viewport', currentRoute, nextVp);
    }
  }

  return plan;
}

/* -------------------------------------------------------------------------- */
/* Bundle walk helpers                                                        */
/* -------------------------------------------------------------------------- */

function randomBundleMeta(rng, runId, productId, tag = 'bundle') {
  const discountType = rng.pick(DISCOUNT_TYPES);
  const discountValue = discountType === 'NONE'
    ? 0
    : discountType === 'PERCENTAGE'
      ? rng.int(5, 25)
      : rng.int(10, 80);
  const minItems = rng.bool(0.65) ? 0 : 1;
  const maxItems = rng.int(Math.max(2, minItems + 1), 6);
  return {
    productId,
    name: uniqueName(runId, tag),
    description: `Randomized bundle walk #${rng.int(100, 999)} (${discountType})`,
    discountType,
    discountValue,
    minItems,
    maxItems,
  };
}

async function bundleDetailValue(page, label) {
  const escaped = label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const item = page.locator('.info-item').filter({
    has: page.locator('.label', { hasText: new RegExp(`^${escaped}$`, 'i') }),
  }).first();
  await item.waitFor({ state: 'visible', timeout: 8000 });
  return squash(await item.locator('.value').innerText());
}

async function openBundleDetail(page, id, expectedHeading) {
  const loaded = page.waitForResponse(
    (r) => r.request().method() === 'GET' && new URL(r.url()).pathname === `${BUNDLES_API}/${id}` && r.ok(),
    { timeout: 15000 },
  ).catch(() => null);
  await goto(page, `/product-bundles/${id}`);
  await loaded;
  const h1 = page.getByRole('heading', { level: 1 }).first();
  await h1.waitFor({ state: 'visible', timeout: 10000 });
  if (expectedHeading) {
    await waitUntil(async () => squash(await h1.innerText()), (text) => text === expectedHeading, {
      timeoutMs: 8000,
      describe: (text) => `bundle detail heading is "${text}", expected "${expectedHeading}"`,
    });
  }
}

async function assertBundleInvariants(page, api, state) {
  const stored = await api.get(`${BUNDLES_API}/${state.bundleId}`);
  verifyBundleMetadataPersistence(stored, state.expected);

  // Verify parent productId never drifted from initial creation
  if (Number(stored.productId) !== Number(state.parentProductId)) {
    throw defect(`parent productId drifted to ${stored.productId}, expected ${state.parentProductId}`);
  }

  // Verify UI <-> API parity on the detail card
  const h1 = page.getByRole('heading', { level: 1 }).first();
  await waitUntil(async () => squash(await h1.innerText()), (text) => text === state.expected.name, {
    timeoutMs: 8000,
    describe: (text) => `UI heading is "${text}", expected "${state.expected.name}"`,
  });

  await waitUntil(
    () => bundleDetailValue(page, 'Discount type'),
    (val) => val === state.expected.discountType,
    { timeoutMs: 5000, describe: (val) => `UI Discount type is "${val}", expected "${state.expected.discountType}"` },
  );

  const uiProductId = await bundleDetailValue(page, 'Product ID');
  const uiDiscountValue = await bundleDetailValue(page, 'Discount value');
  const uiMinItems = await bundleDetailValue(page, 'Min items');
  const uiMaxItems = await bundleDetailValue(page, 'Max items');
  const uiDescription = await bundleDetailValue(page, 'Description');

  const diffs = [];
  if (uiProductId !== String(state.parentProductId)) {
    diffs.push(`UI Product ID="${uiProductId}" (expected "${state.parentProductId}")`);
  }
  if (Number(uiDiscountValue) !== Number(state.expected.discountValue)) {
    diffs.push(`UI Discount value="${uiDiscountValue}" (expected ${state.expected.discountValue})`);
  }
  if (Number(uiMinItems) !== Number(state.expected.minItems)) {
    diffs.push(`UI Min items="${uiMinItems}" (expected ${state.expected.minItems})`);
  }
  if (Number(uiMaxItems) !== Number(state.expected.maxItems)) {
    diffs.push(`UI Max items="${uiMaxItems}" (expected ${state.expected.maxItems})`);
  }
  if (uiDescription !== state.expected.description) {
    diffs.push(`UI Description="${uiDescription}" (expected "${state.expected.description}")`);
  }
  if (diffs.length) {
    throw defect(`bundle detail UI <-> API drift: ${diffs.join('; ')}`);
  }

  // Verify bundle items API <-> UI parity
  const itemRows = page.locator('.items-table tbody tr');
  if (state.item) {
    const { item } = verifyBundleItemPersistence(stored.items, state.item);
    state.item.id = item.id;
    const row = itemRows.filter({ hasText: String(state.childProductId) }).first();
    await row.waitFor({ state: 'visible', timeout: 8000 });
    const expectedOptionalLabel = state.item.optional ? 'Yes' : 'No';
    await waitUntil(
      async () => squash(await row.innerText()),
      (text) => text.includes(String(state.item.quantity))
        && text.includes(expectedOptionalLabel)
        && text.includes(String(state.item.sortOrder)),
      {
        timeoutMs: 5000,
        describe: (text) => `item row reads "${text}", expected qty=${state.item.quantity}, optional=${expectedOptionalLabel}, sort=${state.item.sortOrder}`,
      },
    );
  } else {
    if ((stored.items ?? []).length !== 0) {
      throw defect(`API still holds ${stored.items.length} bundle item(s) when expected 0`);
    }
    await waitUntil(() => itemRows.count(), (n) => n === 0, {
      timeoutMs: 5000,
      describe: (n) => `UI still renders ${n} bundle item row(s) when expected 0`,
    });
  }
}

/* -------------------------------------------------------------------------- */
/* Pricing Simulator helpers                                                  */
/* -------------------------------------------------------------------------- */

async function readSimulatorMetric(resultCard, page, label) {
  const metric = resultCard
    .locator('.metric')
    .filter({ has: page.locator('.metric-label', { hasText: new RegExp(`^${label}$`) }) })
    .first();
  await metric.locator('.metric-value').waitFor({ state: 'visible', timeout: 10000 });
  return squash(await metric.locator('.metric-value').innerText());
}

async function runSimulatorUi(page, { customerExternalId, productSku, quantity, region, currency, durationInMonths }) {
  await goto(page, simulatorSpec.path);
  const scope = scopeLocator(page, simulatorSpec.forms[0].scope);
  await scope.waitFor({ state: 'visible', timeout: 10000 });

  // Fill Customer external ID first to mark the form dirty so loadSimulatorExample cannot overwrite values.
  await fillField(page, scope, simField('Customer external ID'), customerExternalId);
  await fillField(page, scope, simField('Product external ID'), productSku);
  await fillField(page, scope, simField('Quantity'), quantity);
  await fillField(page, scope, simField('List price override'), '');
  await fillField(page, scope, simField('Region'), SIMULATOR_REGION_LABELS[region] ?? region);
  await fillField(page, scope, simField('Currency'), currency);
  await fillField(page, scope, simField('Term (months)'), durationInMonths);
  await fillField(page, scope, simField('Subscription type'), 'New');

  const simButton = page.getByTestId('simulator-simulate');
  await waitUntil(() => simButton.isEnabled(), (enabled) => enabled === true, {
    timeoutMs: 5000,
    describe: () => 'Simulate button stayed disabled after filling Pricing Simulator context',
  });

  const [response] = await Promise.all([
    page.waitForResponse(
      (r) => new URL(r.url()).pathname === SIMULATE_API && r.request().method() === 'POST',
      { timeout: 15000 },
    ),
    simButton.click(),
  ]);
  if (!response.ok()) {
    const body = await response.text().catch(() => '');
    throw new Error(`POST ${SIMULATE_API} returned HTTP ${response.status()}: ${body.slice(0, 200)}`);
  }

  const resultCard = scopeLocator(page, { kind: 'card', title: 'Result' });
  const statusBanner = resultCard.locator('.success-banner[role="status"]');
  await statusBanner.waitFor({ state: 'visible', timeout: 10000 });
  const netText = await readSimulatorMetric(resultCard, page, 'Net');
  const simNet = parseCurrencyAmount(netText);
  if (simNet === null || simNet <= 0) {
    throw new Error(`Pricing Simulator rendered invalid Net "${netText}"`);
  }
  return { simNet, netText };
}

/**
 * Choose a simulator-selectable region without colliding with an existing active price book.
 * Prefers `preferredRegion`; rotates through remaining `SIMULATOR_REGIONS` only if already occupied.
 */
async function resolveAvailableRegion(api, preferredRegion) {
  const ordered = [
    preferredRegion,
    ...SIMULATOR_REGIONS.filter((r) => r !== preferredRegion),
  ];
  for (const candidate of ordered) {
    const existing = await api.get(`${PRICE_BOOKS_API}?region=${encodeURIComponent(candidate)}&size=5`).catch(() => null);
    const rows = existing?.content ?? [];
    const occupied = rows.some((book) => book.region === candidate);
    if (!occupied) return candidate;
  }
  throw blocked(`all simulator regions (${SIMULATOR_REGIONS.join(', ')}) already have active price books`);
}

/* -------------------------------------------------------------------------- */
/* Route/history/viewport helpers                                             */
/* -------------------------------------------------------------------------- */

async function assertRouteHealthy(page, step) {
  await settleOverlays(page).catch(() => {});
  await page.locator('app-root').waitFor({ state: 'attached', timeout: 10000 });
  await page.locator('main mat-spinner, main mat-progress-spinner').first()
    .waitFor({ state: 'detached', timeout: 6000 })
    .catch(() => {});

  const mainLandmark = page.locator('main, [role="main"]').locator('visible=true').first();
  await mainLandmark.waitFor({ state: 'visible', timeout: 10000 });

  const heading = page.locator('main h1, main h2, main [role="heading"], h1, h2').locator('visible=true').first();
  await heading.waitFor({ state: 'visible', timeout: 10000 });

  const rootTextLength = await page.locator('app-root').evaluate((el) => (el.textContent ?? '').trim().length);
  if (rootTextLength === 0) {
    throw defect(`app-root rendered empty text at step ${step.step} (${step.action} ${step.route} @ ${step.viewport})`);
  }

  if (step.route === '/dashboard' && step.viewport === 'mobile') {
    await page.evaluate(() => new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r))));
    const metrics = await page.evaluate(() => ({
      scrollWidth: document.documentElement.scrollWidth,
      innerWidth: window.innerWidth,
    }));
    if (metrics.scrollWidth > metrics.innerWidth + 1) {
      throw defect(
        `/dashboard has horizontal overflow at ${step.width}px: scrollWidth=${metrics.scrollWidth} > innerWidth=${metrics.innerWidth}`,
      );
    }
  }
}

/* -------------------------------------------------------------------------- */
/* Suite                                                                      */
/* -------------------------------------------------------------------------- */

export default {
  id: SUITE_ID,
  backend: 'product',
  random: true,

  async run(ctx) {
    const { page, api, runId } = ctx;

    // ── 1. Randomized Catalog + Product Bundle state-machine walk ─────────────
    await runCheck(ctx, 'random-cpq.catalog-and-bundle-walk', async () => {
      const bundleRng = ctx.rng.fork('catalog-and-bundle-walk');
      const createForm = bundleListSpec.forms[0];

      const parentProduct = await ensure(ctx, 'product', randomProductPayload(bundleRng, runId));
      const childProduct = await ensure(ctx, 'product', randomProductPayload(bundleRng, runId));

      const initialMeta = randomBundleMeta(bundleRng, runId, parentProduct.id, 'bundle');
      const createdBundle = await api.post(BUNDLES_API, initialMeta);
      if (createdBundle?.id === undefined) {
        throw new Error('POST /api/v1/product-bundles returned no id');
      }
      api.track('productBundle', createdBundle.id, `${BUNDLES_API}/${createdBundle.id}`);

      const itemSpec = bundleItemDialogSpec(`/product-bundles/${createdBundle.id}`);
      const itemForm = itemSpec.forms[0];

      await openBundleDetail(page, createdBundle.id, initialMeta.name);

      const walk = await runStateMachineWalk({
        rng: bundleRng,
        suiteId: SUITE_ID,
        seed: ctx.seed,
        steps: ctx.walkSteps ?? 5,
        reloadChance: 0.25,
        initialState: {
          bundleId: createdBundle.id,
          parentProductId: parentProduct.id,
          childProductId: childProduct.id,
          expected: initialMeta,
          item: null,
        },
        reload: async (state) => {
          await openBundleDetail(page, state.bundleId, state.expected.name);
        },
        assertInvariants: async (state) => {
          await assertBundleInvariants(page, api, state);
        },
        actions: [
          {
            name: 'edit-metadata',
            weight: 2,
            async run(state, r) {
              const nextMeta = randomBundleMeta(r, runId, state.parentProductId, 'bundle-ed');
              await page.getByRole('button', { name: 'Edit bundle', exact: true }).click();
              const dialog = scopeLocator(page, { kind: 'dialog', title: 'Edit Product Bundle' });
              await dialog.waitFor({ state: 'visible' });

              const productIdCtrl = controlLocator(dialog, bundleField(createForm, 'Product ID'));
              if (!(await productIdCtrl.isDisabled())) {
                throw defect('Edit Product Bundle dialog left Product ID editable');
              }

              await fillField(page, dialog, bundleField(createForm, 'Name'), nextMeta.name);
              await fillField(page, dialog, bundleField(createForm, 'Description (optional)'), nextMeta.description);
              await fillField(page, dialog, bundleField(createForm, 'Discount type'), nextMeta.discountType);
              await fillField(page, dialog, bundleField(createForm, 'Discount value'), String(nextMeta.discountValue));
              await fillField(page, dialog, bundleField(createForm, 'Min items'), String(nextMeta.minItems));
              await fillField(page, dialog, bundleField(createForm, 'Max items'), String(nextMeta.maxItems));

              const [resp] = await Promise.all([
                page.waitForResponse(
                  (res) => res.request().method() === 'PUT'
                    && new URL(res.url()).pathname === `${BUNDLES_API}/${state.bundleId}`
                    && res.ok(),
                  { timeout: 15000 },
                ),
                dialog.getByRole('button', { name: 'Save', exact: true }).click(),
              ]);
              if (!resp.ok()) throw new Error(`PUT bundle metadata failed: HTTP ${resp.status()}`);
              await dialog.waitFor({ state: 'hidden' });
              await dismissSnackbars(page, { timeoutMs: 600 }).catch(() => {});

              state.expected = nextMeta;
              return `${nextMeta.discountType}=${nextMeta.discountValue}`;
            },
          },
          {
            name: 'add-item',
            weight: 3,
            canRun: (state) => state.item === null,
            async run(state, r) {
              const quantity = r.int(1, 5);
              const sortOrder = r.int(0, 5);
              const optional = r.bool(0.5);

              await page.getByRole('button', { name: 'Add item', exact: true }).click();
              const dialog = scopeLocator(page, { kind: 'dialog', title: 'Add bundle item' });
              await dialog.waitFor({ state: 'visible' });

              await fillField(page, dialog, bundleField(itemForm, 'Product ID'), String(state.childProductId));
              await fillField(page, dialog, bundleField(itemForm, 'Quantity'), String(quantity));
              await fillField(page, dialog, bundleField(itemForm, 'Sort order'), String(sortOrder));
              await fillField(page, dialog, bundleField(itemForm, 'Optional item'), optional);

              await Promise.all([
                page.waitForResponse(
                  (res) => res.request().method() === 'POST'
                    && new URL(res.url()).pathname === `${BUNDLES_API}/${state.bundleId}/items`
                    && res.ok(),
                  { timeout: 15000 },
                ),
                dialog.getByRole('button', { name: 'Add', exact: true }).click(),
              ]);
              await dialog.waitFor({ state: 'hidden' });
              await dismissSnackbars(page, { timeoutMs: 600 }).catch(() => {});

              state.item = {
                productId: state.childProductId,
                quantity,
                sortOrder,
                optional,
              };
              return `qty=${quantity} opt=${optional} sort=${sortOrder}`;
            },
          },
          {
            name: 'edit-item',
            weight: 2,
            canRun: (state) => state.item !== null,
            async run(state, r) {
              const quantity = r.int(1, 6);
              const sortOrder = r.int(0, 6);
              const optional = !state.item.optional;

              const row = page.locator('.items-table tbody tr').filter({ hasText: String(state.childProductId) }).first();
              await row.waitFor({ state: 'visible' });
              await row.getByRole('button', { name: 'Edit', exact: true }).click();

              const dialog = scopeLocator(page, { kind: 'dialog', title: 'Edit bundle item' });
              await dialog.waitFor({ state: 'visible' });

              const productIdCtrl = controlLocator(dialog, bundleField(itemForm, 'Product ID'));
              if (!(await productIdCtrl.isDisabled())) {
                throw defect('Edit bundle item dialog left Product ID editable');
              }

              await fillField(page, dialog, bundleField(itemForm, 'Quantity'), String(quantity));
              await fillField(page, dialog, bundleField(itemForm, 'Sort order'), String(sortOrder));
              await fillField(page, dialog, bundleField(itemForm, 'Optional item'), optional);

              await Promise.all([
                page.waitForResponse(
                  (res) => res.request().method() === 'PUT'
                    && new URL(res.url()).pathname.startsWith(`${BUNDLES_API}/${state.bundleId}/items/`)
                    && res.ok(),
                  { timeout: 15000 },
                ),
                dialog.getByRole('button', { name: 'Save', exact: true }).click(),
              ]);
              await dialog.waitFor({ state: 'hidden' });
              await dismissSnackbars(page, { timeoutMs: 600 }).catch(() => {});

              state.item = {
                ...state.item,
                quantity,
                sortOrder,
                optional,
              };
              return `qty=${quantity} opt=${optional} sort=${sortOrder}`;
            },
          },
          {
            name: 'remove-item',
            weight: 1.5,
            canRun: (state) => state.item !== null && Number(state.expected.minItems) === 0,
            async run(state) {
              const row = page.locator('.items-table tbody tr').filter({ hasText: String(state.childProductId) }).first();
              await row.waitFor({ state: 'visible' });

              const removedResp = page.waitForResponse(
                (res) => res.request().method() === 'DELETE'
                  && new URL(res.url()).pathname.startsWith(`${BUNDLES_API}/${state.bundleId}/items/`)
                  && res.ok(),
                { timeout: 15000 },
              );
              await row.getByRole('button', { name: 'Remove', exact: true }).click();
              await confirmMatDialog(page, {
                title: 'Remove item',
                message: new RegExp(`Remove product ${state.childProductId} from this bundle\\?`),
                click: 'Remove',
              });
              await removedResp;
              await dismissSnackbars(page, { timeoutMs: 600 }).catch(() => {});
              await row.waitFor({ state: 'detached', timeout: 10000 });

              state.item = null;
              return `removed product ${state.childProductId}`;
            },
          },
        ],
      });

      return `seed=${ctx.seed} | bundle=${createdBundle.id} parent=${parentProduct.id} (${walk.transcript.length} steps): ${walk.summary}`;
    });

    // ── 2. Cross-service CRM -> Pricing Simulator -> Quote consistency oracle ─
    await runCheck(ctx, 'random-cpq.crm-to-simulator-to-quote-journey', async () => {
      const requiredBackends = ['crm', 'product', 'pricing', 'pricebook', 'quote', 'pricingExecute'];
      for (const key of requiredBackends) {
        const why = blockedReason(ctx.preflight, key);
        if (why) throw blocked(why, { blockedBy: key });
      }

      const journeyRng = ctx.rng.fork('crm-to-simulator-to-quote-journey');
      const scenario = buildCommercialScenario(journeyRng, runId);

      // 1. Seed Account + Contact + Lead, advance Lead and convert to Deal in UI.
      const account = await ensure(ctx, 'organization', scenario.org);
      const contact = await ensure(ctx, 'contact', {
        ...scenario.contact,
        organizationId: account.id,
      });
      const lead = await ensure(ctx, 'lead', {
        ...scenario.lead,
        organizationId: account.id,
        contactId: contact.id,
      });

      await api.post(`${LEADS_API}/${lead.id}/contact`);
      await api.post(`${LEADS_API}/${lead.id}/qualify`);
      await openLead(page, lead, 'QUALIFIED');
      await withNativeDialog(
        page,
        { type: 'confirm', message: new RegExp(`Convert ".+" to a deal\\?`) },
        () => page.getByRole('button', { name: 'Convert to Deal', exact: true }).first().click(),
      );
      await page.waitForURL(/\/deals\/(\d+)$/, { timeout: 15000 });
      const dealId = page.url().match(/\/deals\/(\d+)$/)[1];
      api.track('deal', dealId, `/api/v1/deals/${dealId}`);
      await expectLeadApiStatus(api, lead.id, 'CONVERTED');

      let deal = await api.get(`/api/v1/deals/${dealId}`);
      await openDeal(page, deal, 'PROSPECTING');
      for (let i = 1; i <= scenario.dealAdvances; i++) {
        const targetStage = STAGES[i].value;
        await page.getByRole('button', { name: 'Advance Stage', exact: true }).first().click();
        deal = await expectDealApiStage(api, deal.id, targetStage);
      }

      // 2. Seed Product + regional non-default Price Book + Entry + Pricing Customer.
      const product = await ensure(ctx, 'product', scenario.product);
      const activeRegion = await resolveAvailableRegion(api, scenario.priceBook.region);
      const priceBook = await ensure(ctx, 'priceBook', {
        ...scenario.priceBook,
        region: activeRegion,
        currency: 'USD',
        isDefault: false,
      });

      const entryPath = `${PRICE_BOOKS_API}/${priceBook.id}/entries`;
      const entry = await api.post(entryPath, {
        productExternalId: product.sku,
        listPrice: scenario.product.listPrice,
        currency: 'USD',
      });
      if (entry?.id === undefined) {
        throw new Error('POST price-book entry returned no id');
      }
      api.track('priceBookEntry', entry.id, `${entryPath}/${entry.id}`);

      const customerExternalId = account.uuid || uniqueName(runId, 'acct');
      const pricingCustomer = await ensure(ctx, 'pricingCustomer', {
        ...scenario.pricingCustomer,
        externalId: customerExternalId,
        region: activeRegion,
      });

      // 3. Run Pricing Simulator in the UI and capture simulated Net.
      const { simNet } = await runSimulatorUi(page, {
        customerExternalId: pricingCustomer.externalId,
        productSku: product.sku,
        quantity: scenario.quantity,
        region: activeRegion,
        currency: 'USD',
        durationInMonths: scenario.durationInMonths,
      });

      // 4. Create Quote linked to Deal + Customer + same region, add Product, Calculate in UI.
      const quote = await ensure(ctx, 'quote', {
        name: uniqueName(runId, 'journey-quote'),
        dealExternalId: deal.uuid ?? String(deal.id),
        customerExternalId: pricingCustomer.externalId,
        region: activeRegion,
        currency: 'USD',
        durationInMonths: scenario.durationInMonths,
      });

      await api.post(`${QUOTES_API}/${quote.id}/line-items`, {
        productExternalId: product.sku,
        productName: product.name,
        lineItemType: 'SAAS_SEAT_NAMED',
        listPrice: scenario.product.listPrice,
        quantity: scenario.quantity,
      });

      await openQuoteDetail(page, quote.id);
      const calcBtn = page.getByRole('button', { name: 'Calculate', exact: true }).first();
      await calcBtn.waitFor({ state: 'visible', timeout: 10000 });
      const [calcResp] = await Promise.all([
        page.waitForResponse(
          (r) => new URL(r.url()).pathname === `${QUOTES_API}/${quote.id}/calculate` && r.request().method() === 'POST',
          { timeout: 30000 },
        ),
        calcBtn.click(),
      ]);
      if (!calcResp.ok()) {
        const body = await calcResp.text().catch(() => '');
        throw new Error(`POST ${QUOTES_API}/${quote.id}/calculate returned HTTP ${calcResp.status()}: ${body.slice(0, 200)}`);
      }

      const calculatedQuote = await api.get(`${QUOTES_API}/${quote.id}`);
      const quoteNet = Number(calculatedQuote.totalAmount ?? calculatedQuote.netPrice);
      const comparison = compareSimulatorAndQuoteNet(simNet, quoteNet);
      if (!comparison.ok) {
        throw defect(
          `cross-service pricing drift [seed=${ctx.seed}] region=${activeRegion} sku=${product.sku} qty=${scenario.quantity}: ${comparison.detail}`,
        );
      }

      return `seed=${ctx.seed} | lead=${lead.id}->deal=${deal.id}(${deal.stage}) | region=${activeRegion} qty=${scenario.quantity}x$${scenario.product.listPrice.toFixed(2)} term=${scenario.durationInMonths}m | ${comparison.detail}`;
    });

    // ── 3. Randomized Route / History / Viewport walk ─────────────────────────
    await runCheck(ctx, 'random-cpq.route-history-viewport-walk', async () => {
      const routeRng = ctx.rng.fork('route-history-viewport-walk');
      const plan = planRouteWalk(routeRng, ROUTES, ctx.walkSteps ?? 8);
      const originalViewport = page.viewportSize() ?? { width: 1280, height: 720 };
      const transcript = [];
      let currentViewport = null;

      try {
        for (const step of plan) {
          const vpChanged = currentViewport !== step.viewport;
          if (step.action === 'goto') {
            if (vpChanged) {
              await page.setViewportSize({ width: step.width, height: step.height });
              currentViewport = step.viewport;
            }
            await goto(page, step.route);
          } else if (step.action === 'back') {
            if (vpChanged) {
              await page.setViewportSize({ width: step.width, height: step.height });
              currentViewport = step.viewport;
            }
            await page.goBack({ waitUntil: 'domcontentloaded' });
            await waitUntil(
              () => new URL(page.url()).pathname,
              (pathname) => pathname === step.route,
              {
                timeoutMs: 8000,
                describe: (pathname) => `step ${step.step}: goBack landed on "${pathname}", expected "${step.route}"`,
              },
            );
          } else if (step.action === 'forward') {
            if (vpChanged) {
              await page.setViewportSize({ width: step.width, height: step.height });
              currentViewport = step.viewport;
            }
            await page.goForward({ waitUntil: 'domcontentloaded' });
            await waitUntil(
              () => new URL(page.url()).pathname,
              (pathname) => pathname === step.route,
              {
                timeoutMs: 8000,
                describe: (pathname) => `step ${step.step}: goForward landed on "${pathname}", expected "${step.route}"`,
              },
            );
          } else if (step.action === 'viewport') {
            await page.setViewportSize({ width: step.width, height: step.height });
            currentViewport = step.viewport;
            await page.evaluate(() => new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r))));
          }

          await assertRouteHealthy(page, step);
          transcript.push(`${step.step}:${step.action}(${step.route}@${step.viewport})`);
        }
      } finally {
        await page.setViewportSize(originalViewport).catch(() => {});
      }

      return `seed=${ctx.seed} | ${plan.length} steps: ${transcript.join(' -> ')}`;
    });
  },
};
