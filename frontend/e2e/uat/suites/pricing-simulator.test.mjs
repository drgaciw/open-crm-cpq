import { describe, test } from 'node:test';
import assert from 'node:assert/strict';
import { page as baseSimulatorSpec } from '../specs/simulator.mjs';
import suite, {
  buildSimulatorShellSpec,
  selectSimulatorInputs,
  parseCurrencyAmount,
  validatePricingOutput,
} from './pricing-simulator.mjs';

describe('pricing-simulator suite metadata and shell spec', () => {
  test('exports expected suite id and pricing backend', () => {
    assert.equal(suite.id, 'pricing-simulator');
    assert.equal(suite.backend, 'pricing');
    assert.equal(typeof suite.run, 'function');
  });

  test('buildSimulatorShellSpec keeps simulator path/heading, adds Line type label, and does not mutate base spec', () => {
    const beforeLabels = [...baseSimulatorSpec.cards[0].labels];
    const derived = buildSimulatorShellSpec(baseSimulatorSpec);

    assert.equal(derived.id, 'pricing-simulator');
    assert.equal(derived.backend, 'pricing');
    assert.equal(derived.path, '/pricing/simulator');
    assert.equal(derived.heading, 'Pricing Simulator');
    assert.equal(derived.sidebar, 'Pricing Simulator');
    assert.ok(derived.cards[0].labels.includes('Line type'));
    assert.deepEqual(baseSimulatorSpec.cards[0].labels, beforeLabels);
  });
});

describe('selectSimulatorInputs', () => {
  test('uses DEMO-NA / DEMO-SKU-002 with no override when seeded DEMO-NA book exists', () => {
    const inputs = selectSimulatorInputs({
      customerExternalId: 'UAT-123-pricingCustomer-1',
      hasDemoBook: true,
    });
    assert.deepEqual(inputs, {
      customerExternalId: 'UAT-123-pricingCustomer-1',
      productExternalId: 'DEMO-SKU-002',
      region: 'DEMO-NA',
      currency: 'USD',
      quantity: 5,
      durationInMonths: 12,
      subscriptionType: 'NEW',
      listPriceOverride: null,
    });
  });

  test('falls back to North America + listPriceOverride when DEMO-NA book is absent', () => {
    const inputs = selectSimulatorInputs({
      customerExternalId: 'UAT-123-pricingCustomer-1',
      hasDemoBook: false,
      fallbackSku: 'UAT-SKU-1',
    });
    assert.equal(inputs.region, 'North America');
    assert.equal(inputs.productExternalId, 'UAT-SKU-1');
    assert.equal(inputs.listPriceOverride, '50');
  });
});

describe('parseCurrencyAmount', () => {
  test('parses formatted USD, EUR, GBP, and negative currency strings', () => {
    assert.equal(parseCurrencyAmount('$150.00'), 150);
    assert.equal(parseCurrencyAmount('€1,234.56'), 1234.56);
    assert.equal(parseCurrencyAmount('£0.00'), 0);
    assert.equal(parseCurrencyAmount('-$25.50'), -25.5);
  });

  test('returns null for blank or placeholder values', () => {
    assert.equal(parseCurrencyAmount(''), null);
    assert.equal(parseCurrencyAmount('—'), null);
    assert.equal(parseCurrencyAmount('-'), null);
    assert.equal(parseCurrencyAmount('N/A'), null);
  });
});

describe('validatePricingOutput', () => {
  const validExecute = {
    statusText: 'Audited execute OK — approval APPROVED · 14 ms',
    mode: 'execute',
    netText: '$150.00',
    arrText: '$1,800.00',
    marginText: '40%',
    lineCells: ['DEMO-SKU-002', '5', '$30.00', '$30.00', '$150.00'],
    expectedProductSku: 'DEMO-SKU-002',
    expectedQty: 5,
  };

  test('passes for a valid Audited execute result', () => {
    const res = validatePricingOutput(validExecute);
    assert.equal(res.ok, true);
    assert.deepEqual(res.problems, []);
    assert.match(res.summary, /Net \$150\.00/);
    assert.match(res.summary, /ARR \$1,800\.00/);
  });

  test('passes for a valid non-audited Simulate result even when margin is placeholder -%', () => {
    const res = validatePricingOutput({
      ...validExecute,
      mode: 'simulate',
      statusText: 'Simulation OK — not audited — approval COMPLIANT · 9 ms',
      marginText: '-%',
    });
    assert.equal(res.ok, true);
    assert.deepEqual(res.problems, []);
  });

  test('reports problems when status banner, numeric metrics, or line row are invalid', () => {
    const res = validatePricingOutput({
      statusText: 'Simulation failed',
      mode: 'execute',
      netText: '—',
      arrText: 'NaN',
      marginText: 'bad',
      lineCells: ['WRONG-SKU', '2', '—', '$10.00', '$20.00'],
      expectedProductSku: 'DEMO-SKU-002',
      expectedQty: 5,
    });
    assert.equal(res.ok, false);
    assert.ok(res.problems.length >= 5);
  });
});
