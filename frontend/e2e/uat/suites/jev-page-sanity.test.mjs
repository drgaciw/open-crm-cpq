import { test } from 'node:test';
import assert from 'node:assert/strict';
import { ROUTES, evaluateSanityVerdict } from './jev-page-sanity.mjs';

const EXPECTED_ROUTES = [
  '/dashboard',
  '/organizations',
  '/contacts',
  '/leads',
  '/deals',
  '/deals/kanban',
  '/catalog',
  '/quotes',
  '/approvals',
  '/price-books',
  '/pricing-customers',
  '/rule-sets',
  '/product-bundles',
  '/pricing/simulator',
  '/contracts',
  '/assets',
  '/crm-wizard',
  '/cpq-wizard',
  '/sagas',
];

test('ROUTES covers all 19 application routes without duplicates', () => {
  assert.equal(ROUTES.length, 19);
  assert.equal(new Set(ROUTES).size, 19);
  for (const route of EXPECTED_ROUTES) {
    assert.ok(ROUTES.includes(route), `expected ROUTES to include ${route}`);
  }
});

test('evaluateSanityVerdict returns info with empty flags and disagreements on a clean page', () => {
  const result = evaluateSanityVerdict(
    { error: 0.05, garbage: 0.02, empty: 0.1 },
    { error: false, garbage: false, garbageHit: null },
  );
  assert.deepEqual(result, {
    flags: [],
    disagreements: [],
    severity: 'info',
  });
});

test('evaluateSanityVerdict flags scores strictly greater than flagThreshold (default 0.7)', () => {
  const boundary = evaluateSanityVerdict(
    { error: 0.5, garbage: 0.5, empty: 0.7 },
    { error: false, garbage: false, garbageHit: null },
  );
  assert.deepEqual(boundary.flags, []);
  assert.deepEqual(boundary.disagreements, []);
  assert.equal(boundary.severity, 'info');

  const above = evaluateSanityVerdict(
    { error: 0.1, garbage: 0.05, empty: 0.71 },
    { error: false, garbage: false, garbageHit: null },
  );
  assert.deepEqual(above.flags, ['empty=0.71']);
  assert.deepEqual(above.disagreements, []);
  assert.equal(above.severity, 'review');

  const custom = evaluateSanityVerdict(
    { error: 0.1, garbage: 0.05, empty: 0.6 },
    { error: false, garbage: false, garbageHit: null },
    { flagThreshold: 0.55 },
  );
  assert.deepEqual(custom.flags, ['empty=0.60']);
  assert.equal(custom.severity, 'review');
});

test('evaluateSanityVerdict detects disagreements between model (> 0.5) and deterministic checks', () => {
  const modelYesDetNo = evaluateSanityVerdict(
    { error: 0.62, garbage: 0.05, empty: 0.1 },
    { error: false, garbage: false, garbageHit: null },
  );
  assert.deepEqual(modelYesDetNo.flags, []);
  assert.deepEqual(modelYesDetNo.disagreements, ['error: model 0.62 vs deterministic false']);
  assert.equal(modelYesDetNo.severity, 'review');

  const modelNoDetYes = evaluateSanityVerdict(
    { error: 0.05, garbage: 0.12, empty: 0.1 },
    { error: false, garbage: true, garbageHit: 'NaN' },
  );
  assert.deepEqual(modelNoDetYes.flags, []);
  assert.deepEqual(modelNoDetYes.disagreements, ['garbage: model 0.12 vs deterministic true ("NaN")']);
  assert.equal(modelNoDetYes.severity, 'review');
});

test('evaluateSanityVerdict marks review when model and deterministic agree on a flagged issue', () => {
  const bothError = evaluateSanityVerdict(
    { error: 0.88, garbage: 0.01, empty: 0.2 },
    { error: true, garbage: false, garbageHit: null },
  );
  assert.deepEqual(bothError.flags, ['error=0.88']);
  assert.deepEqual(bothError.disagreements, []);
  assert.equal(bothError.severity, 'review');
});
