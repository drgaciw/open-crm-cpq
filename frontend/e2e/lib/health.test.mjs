/**
 * Unit tests for per-check execution and timing telemetry in health.mjs.
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import { createReport } from './report.mjs';
import { runCheck, blocked, gap, inconclusive, defect } from './health.mjs';

function fakePage(url = 'http://localhost:4200/organizations') {
  const emptyLocator = {
    count: async () => 0,
    first() {
      return emptyLocator;
    },
    getByRole() {
      return emptyLocator;
    },
    isVisible: async () => false,
    click: async () => {},
    waitFor: async () => {},
  };
  return {
    url: () => url,
    locator: () => emptyLocator,
    getByRole: () => emptyLocator,
    keyboard: { press: async () => {} },
    screenshot: async () => {},
  };
}

function createCtx(overrides = {}) {
  return {
    page: fakePage(),
    report: createReport('health-unit', { write: false, log: false }),
    monitor: { drain: () => [] },
    ...overrides,
  };
}

test('runCheck records durationMs on PASS and preserves hypothesis', async (t) => {
  let now = 1000;
  t.mock.method(Date, 'now', () => now);
  const ctx = createCtx();

  const ok = await runCheck(
    ctx,
    'org.pass',
    async () => {
      now += 240;
      return 'all good';
    },
    { hypothesis: 'H-PASS' },
  );

  assert.equal(ok, true);
  assert.equal(ctx.report.entries.length, 1);
  assert.equal(ctx.report.entries[0].status, 'PASS');
  assert.equal(ctx.report.entries[0].detail, 'all good');
  assert.equal(ctx.report.entries[0].hypothesis, 'H-PASS');
  assert.equal(ctx.report.entries[0].durationMs, 240);
});

test('runCheck records durationMs on FAIL and preserves evidence', async (t) => {
  let now = 2000;
  t.mock.method(Date, 'now', () => now);
  const ctx = createCtx({ page: fakePage('http://localhost:4200/deals') });

  const ok = await runCheck(ctx, 'deals.fail', async () => {
    now += 515;
    throw new Error('button missing');
  });

  assert.equal(ok, false);
  assert.equal(ctx.report.entries.length, 1);
  assert.equal(ctx.report.entries[0].status, 'FAIL');
  assert.equal(ctx.report.entries[0].detail, 'button missing');
  assert.deepEqual(ctx.report.entries[0].evidence, { url: 'http://localhost:4200/deals' });
  assert.equal(ctx.report.entries[0].durationMs, 515);
});

test('runCheck records durationMs on EXPECTED_FAIL (Defect with hypothesis) and preserves hypothesis and evidence', async (t) => {
  let now = 3000;
  t.mock.method(Date, 'now', () => now);
  const ctx = createCtx();

  const ok = await runCheck(
    ctx,
    'org.defect',
    async () => {
      now += 310;
      throw defect('known bug');
    },
    { hypothesis: 'H-CRM-001' },
  );

  assert.equal(ok, false);
  assert.equal(ctx.report.entries[0].status, 'EXPECTED_FAIL');
  assert.equal(ctx.report.entries[0].hypothesis, 'H-CRM-001');
  assert.deepEqual(ctx.report.entries[0].evidence, { url: 'http://localhost:4200/organizations' });
  assert.equal(ctx.report.entries[0].durationMs, 310);
});

test('runCheck records durationMs on Outcome throws (blocked, gap, inconclusive) and preserves extra metadata', async (t) => {
  let now = 4000;
  t.mock.method(Date, 'now', () => now);
  const ctx = createCtx();

  const r1 = await runCheck(
    ctx,
    'quote.blocked',
    async () => {
      now += 120;
      throw blocked('quote-service down', { blockedBy: 'preflight.quotes' });
    },
    { hypothesis: 'H-BLK' },
  );
  const r2 = await runCheck(
    ctx,
    'kanban.gap',
    async () => {
      now += 75;
      throw gap('drag and drop absent', { hypothesis: 'H-GAP' });
    },
  );
  const r3 = await runCheck(
    ctx,
    'jev.inconclusive',
    async () => {
      now += 640;
      throw inconclusive('confidence below gate');
    },
  );

  assert.deepEqual([r1, r2, r3], [false, false, false]);
  assert.deepEqual(
    ctx.report.entries.map((e) => ({
      id: e.id,
      status: e.status,
      durationMs: e.durationMs,
      hypothesis: e.hypothesis,
      blockedBy: e.blockedBy,
    })),
    [
      { id: 'quote.blocked', status: 'BLOCKED', durationMs: 120, hypothesis: 'H-BLK', blockedBy: 'preflight.quotes' },
      { id: 'kanban.gap', status: 'GAP', durationMs: 75, hypothesis: 'H-GAP', blockedBy: undefined },
      { id: 'jev.inconclusive', status: 'INCONCLUSIVE', durationMs: 640, hypothesis: undefined, blockedBy: undefined },
    ],
  );
});

test('runCheck records durationMs when browser health monitor fails a check', async (t) => {
  let now = 5000;
  t.mock.method(Date, 'now', () => now);
  let drainCalls = 0;
  const ctx = createCtx({
    monitor: {
      drain: () => {
        drainCalls += 1;
        return drainCalls === 2 ? [{ kind: 'http5xx', text: '500 GET /api/v1/deals' }] : [];
      },
    },
  });

  const ok = await runCheck(ctx, 'deals.health', async () => {
    now += 190;
    return 'rendered';
  });

  assert.equal(ok, false);
  assert.equal(ctx.report.entries[0].status, 'FAIL');
  assert.match(ctx.report.entries[0].detail, /browser health: http5xx/);
  assert.equal(ctx.report.entries[0].durationMs, 190);
});
