import { describe, test } from 'node:test';
import assert from 'node:assert/strict';
import { createRng } from '../lib/random.mjs';
import { ROUTES } from './jev-page-sanity.mjs';
import suite, {
  buildCommercialScenario,
  compareSimulatorAndQuoteNet,
  planRouteWalk,
} from './random-cpq-journey.mjs';

describe('random-cpq-journey suite metadata', () => {
  test('exports expected suite id, backend, random flag, and run function', () => {
    assert.equal(suite.id, 'random-cpq-journey');
    assert.equal(suite.backend, 'product');
    assert.equal(suite.random, true);
    assert.equal(typeof suite.run, 'function');
  });
});

describe('buildCommercialScenario', () => {
  const VALID_REGIONS = new Set(['NA', 'EMEA', 'APAC', 'LATAM']);
  const VALID_DURATIONS = new Set([12, 24, 36]);

  test('produces coherent cross-service commercial payloads across many seeds', () => {
    const runId = 'UCPQ1';
    const seenRegions = new Set();
    const seenQuantities = new Set();
    const seenAdvances = new Set();

    for (let s = 1; s <= 50; s++) {
      const scenario = buildCommercialScenario(createRng(s), runId);

      assert.ok(scenario.org && typeof scenario.org === 'object');
      assert.ok(scenario.contact && typeof scenario.contact === 'object');
      assert.ok(scenario.lead && typeof scenario.lead === 'object');
      assert.ok(scenario.product && typeof scenario.product === 'object');
      assert.ok(scenario.priceBook && typeof scenario.priceBook === 'object');
      assert.ok(scenario.pricingCustomer && typeof scenario.pricingCustomer === 'object');

      // UAT-<runId>- prefix discipline on every named record
      assert.ok(scenario.org.name.startsWith(`UAT-${runId}-`));
      assert.ok(scenario.contact.lastName.startsWith(`UAT-${runId}-`));
      assert.ok(scenario.lead.title.startsWith(`UAT-${runId}-`));
      assert.ok(scenario.product.sku.startsWith(`UAT-${runId}-`));
      assert.ok(scenario.product.name.startsWith(`UAT-${runId}-`));
      assert.ok(scenario.priceBook.name.startsWith(`UAT-${runId}-`));
      assert.ok(scenario.pricingCustomer.name.startsWith(`UAT-${runId}-`));

      // Cross-entity coherence
      assert.equal(scenario.pricingCustomer.region, scenario.priceBook.region);
      assert.ok(
        VALID_REGIONS.has(scenario.priceBook.region),
        `priceBook.region "${scenario.priceBook.region}" must be a simulator-selectable region`,
      );
      assert.equal(scenario.priceBook.isDefault, false);
      assert.equal(scenario.currency, 'USD');
      assert.equal(scenario.product.currency, 'USD');
      assert.equal(scenario.priceBook.currency, 'USD');

      // Valid commercial numeric ranges
      assert.ok(
        typeof scenario.product.listPrice === 'number'
          && Number.isFinite(scenario.product.listPrice)
          && scenario.product.listPrice > 0,
        `invalid listPrice: ${scenario.product.listPrice}`,
      );
      assert.equal(Number(scenario.product.listPrice.toFixed(2)), scenario.product.listPrice);
      assert.ok(
        Number.isInteger(scenario.quantity) && scenario.quantity >= 2 && scenario.quantity <= 10,
        `quantity out of 2..10: ${scenario.quantity}`,
      );
      assert.ok(
        VALID_DURATIONS.has(scenario.durationInMonths),
        `unexpected durationInMonths: ${scenario.durationInMonths}`,
      );
      assert.ok(
        Number.isInteger(scenario.dealAdvances) && scenario.dealAdvances >= 1 && scenario.dealAdvances <= 3,
        `dealAdvances out of 1..3: ${scenario.dealAdvances}`,
      );

      seenRegions.add(scenario.priceBook.region);
      seenQuantities.add(scenario.quantity);
      seenAdvances.add(scenario.dealAdvances);
    }

    assert.equal(seenRegions.size, 4, 'should cover all 4 simulator regions');
    assert.ok(seenQuantities.size >= 5, 'should vary quantity across seeds');
    assert.deepEqual([...seenAdvances].sort((a, b) => a - b), [1, 2, 3]);
  });

  test('is deterministic for identical seeds and varies across different seeds', () => {
    const a = buildCommercialScenario(createRng(20261218), 'UDET');
    const b = buildCommercialScenario(createRng(20261218), 'UDET');
    const c = buildCommercialScenario(createRng(991122), 'UDET');

    const projection = (sc) => ({
      orgIndustry: sc.org.industry,
      orgCity: sc.org.city,
      orgPhone: sc.org.phone,
      contactFirst: sc.contact.firstName,
      contactTitle: sc.contact.jobTitle,
      leadSource: sc.lead.source,
      leadPriority: sc.lead.priority,
      leadValue: sc.lead.estimatedValue,
      productType: sc.product.productType,
      productCategory: sc.product.category,
      listPrice: sc.product.listPrice,
      region: sc.priceBook.region,
      customerSegment: sc.pricingCustomer.segment,
      quantity: sc.quantity,
      durationInMonths: sc.durationInMonths,
      dealAdvances: sc.dealAdvances,
    });

    assert.deepEqual(projection(a), projection(b));
    assert.notDeepEqual(projection(a), projection(c));
  });
});

describe('compareSimulatorAndQuoteNet', () => {
  test('passes for exact match and differences within tolerance (including floating-point boundary)', () => {
    const exact = compareSimulatorAndQuoteNet(1250.5, 1250.5);
    assert.equal(exact.ok, true);
    assert.equal(exact.diff, 0);
    assert.match(exact.detail, /1250\.50/);

    // 100.01 - 100 in IEEE-754 is 0.010000000000005116; boundary must still pass at tol=0.01
    const boundary = compareSimulatorAndQuoteNet(100.01, 100.0, 0.01);
    assert.equal(boundary.ok, true);
    assert.ok(boundary.diff <= 0.01);

    const custom = compareSimulatorAndQuoteNet(500.25, 500.0, 0.5);
    assert.equal(custom.ok, true);
    assert.equal(custom.diff, 0.25);
  });

  test('fails when simulator and quote nets drift beyond tolerance', () => {
    const drifted = compareSimulatorAndQuoteNet(100.02, 100.0, 0.01);
    assert.equal(drifted.ok, false);
    assert.equal(drifted.diff, 0.02);
    assert.match(drifted.detail, /100\.02.*100\.00/);

    const strictZero = compareSimulatorAndQuoteNet(50.005, 50.0, 0);
    assert.equal(strictZero.ok, false);
    assert.equal(strictZero.diff, 0.005);
  });

  test('fails cleanly when either value or tolerance is non-finite or non-numeric', () => {
    for (const [sim, quote] of [
      [Number.NaN, 100],
      [100, Number.POSITIVE_INFINITY],
      [Number.NEGATIVE_INFINITY, 100],
      [null, 100],
      [100, undefined],
      ['100', 100],
    ]) {
      const result = compareSimulatorAndQuoteNet(sim, quote);
      assert.equal(result.ok, false, `expected ok=false for (${String(sim)}, ${String(quote)})`);
      assert.equal(Number.isNaN(result.diff), true);
      assert.equal(typeof result.detail, 'string');
      assert.ok(result.detail.length > 0);
    }

    const badTol = compareSimulatorAndQuoteNet(10, 10, -0.01);
    assert.equal(badTol.ok, false);
  });
});

describe('planRouteWalk', () => {
  const VALID_ACTIONS = new Set(['goto', 'back', 'forward', 'viewport']);

  test('is deterministic for the same seed, varies across seeds, and does not mutate routes', () => {
    const snapshot = ROUTES.slice();
    const planA = planRouteWalk(createRng(20261218), ROUTES, 8);
    const planB = planRouteWalk(createRng(20261218), ROUTES, 8);
    const planC = planRouteWalk(createRng(991122), ROUTES, 8);

    assert.deepEqual(ROUTES, snapshot, 'input routes array must not be mutated');
    assert.deepEqual(planA, planB);
    assert.notDeepEqual(planA, planC);
    assert.equal(planA.length, 8);
  });

  test('explicitly represents desktop/mobile switches and valid browser history transitions', () => {
    let sawBack = false;
    let sawForward = false;

    for (let s = 1; s <= 30; s++) {
      const steps = 8;
      const plan = planRouteWalk(createRng(s), ROUTES, steps);
      assert.equal(plan.length, steps);

      const viewports = new Set();
      const history = [];
      let cursor = -1;
      let sawDashboardMobile = false;

      for (let i = 0; i < plan.length; i++) {
        const entry = plan[i];
        assert.equal(entry.step, i);
        assert.ok(VALID_ACTIONS.has(entry.action), `unexpected action: ${entry.action}`);
        assert.ok(ROUTES.includes(entry.route), `route not in ROUTES: ${entry.route}`);
        assert.ok(entry.viewport === 'desktop' || entry.viewport === 'mobile');
        if (entry.viewport === 'desktop') {
          assert.equal(entry.width, 1440);
          assert.equal(entry.height, 900);
        } else {
          assert.equal(entry.width, 390);
          assert.equal(entry.height, 844);
        }
        viewports.add(entry.viewport);

        if (entry.action === 'goto') {
          history.splice(cursor + 1);
          history.push(entry.route);
          cursor = history.length - 1;
        } else if (entry.action === 'back') {
          assert.ok(cursor > 0, `back scheduled at cursor=${cursor} (seed=${s}, step=${i})`);
          cursor -= 1;
          assert.equal(entry.route, history[cursor]);
          sawBack = true;
        } else if (entry.action === 'forward') {
          assert.ok(cursor < history.length - 1, `forward scheduled at cursor=${cursor} (seed=${s}, step=${i})`);
          cursor += 1;
          assert.equal(entry.route, history[cursor]);
          sawForward = true;
        } else if (entry.action === 'viewport') {
          assert.ok(cursor >= 0);
          assert.equal(entry.route, history[cursor]);
        }

        if (entry.route === '/dashboard' && entry.viewport === 'mobile') {
          sawDashboardMobile = true;
        }
      }

      assert.equal(viewports.has('desktop'), true, `seed=${s} missing desktop viewport`);
      assert.equal(viewports.has('mobile'), true, `seed=${s} missing mobile viewport`);
      assert.equal(sawDashboardMobile, true, `seed=${s} missing mobile /dashboard check`);
    }

    assert.equal(sawBack, true, 'back navigation should occur across seeds');
    assert.equal(sawForward, true, 'forward navigation should occur across seeds');
  });

  test('handles small step counts and validates inputs', () => {
    assert.deepEqual(planRouteWalk(createRng(1), ROUTES, 0), []);
    const twoSteps = planRouteWalk(createRng(2), ['/dashboard', '/quotes'], 2);
    assert.equal(twoSteps.length, 2);
    assert.deepEqual(new Set(twoSteps.map((s) => s.viewport)), new Set(['desktop', 'mobile']));

    assert.throws(() => planRouteWalk(createRng(1), [], 5), /routes/i);
    assert.throws(() => planRouteWalk(createRng(1), ROUTES, -1), /steps/i);
  });
});
