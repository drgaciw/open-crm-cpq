import { describe, test } from 'node:test';
import assert from 'node:assert/strict';
import { Defect, Outcome, blocked, defect } from '../../lib/health.mjs';
import {
  hashSeed,
  createRng,
  randomOrgPayload,
  randomContactPayload,
  randomLeadPayload,
  randomDealPayload,
  randomProductPayload,
  randomPricingCustomerPayload,
  randomPriceBookPayload,
  randomQuoteHeaderEdit,
  formatTranscript,
  runStateMachineWalk,
} from './random.mjs';
import { parseCliOptions } from '../../uat-full.mjs';

describe('hashSeed', () => {
  test('normalizes integer numbers via unsigned 32-bit shift', () => {
    assert.equal(hashSeed(0), 0);
    assert.equal(hashSeed(20261218), 20261218);
    assert.equal(hashSeed(-1), 0xffffffff);
    assert.equal(hashSeed(0x100000001), 1);
  });

  test('normalizes integer strings identically to integer numbers for replay idempotency', () => {
    assert.equal(hashSeed('20261218'), 20261218);
    assert.equal(hashSeed('0'), 0);
    assert.equal(hashSeed('-1'), 0xffffffff);
    for (const raw of ['smoke-run', '20261218:quotes', 42, 3.14, '']) {
      const h = hashSeed(raw);
      assert.equal(Number.isInteger(h), true);
      assert.ok(h >= 0 && h <= 0xffffffff);
      assert.equal(hashSeed(String(h)), h, `replay of ${String(raw)} must be idempotent`);
    }
  });

  test('hashes arbitrary strings deterministically with 32-bit FNV-1a', () => {
    assert.equal(hashSeed(''), 0x811c9dc5);
    assert.equal(hashSeed('hello'), hashSeed('hello'));
    assert.notEqual(hashSeed('seed:alpha'), hashSeed('seed:beta'));
    assert.equal(hashSeed('foobar'), 0xbf9cf968);
  });
});

describe('createRng', () => {
  test('produces deterministic repeatable streams for identical seeds and diverges for different seeds', () => {
    const a = createRng(20261218);
    const b = createRng('20261218');
    const c = createRng(20261219);

    assert.equal(a.seed, 20261218);
    assert.equal(b.seed, 20261218);

    const seqA = Array.from({ length: 20 }, () => a.next());
    const seqB = Array.from({ length: 20 }, () => b.next());
    const seqC = Array.from({ length: 20 }, () => c.next());

    assert.deepEqual(seqA, seqB);
    assert.notDeepEqual(seqA, seqC);
  });

  test('next() always yields floats in [0, 1)', () => {
    const rng = createRng('bounds-check');
    let min = 1;
    let max = 0;
    for (let i = 0; i < 2000; i++) {
      const v = rng.next();
      assert.equal(typeof v, 'number');
      assert.ok(v >= 0 && v < 1, `out of bounds: ${v}`);
      if (v < min) min = v;
      if (v > max) max = v;
    }
    assert.ok(min < 0.05 && max > 0.95, `poor spread: min=${min}, max=${max}`);
  });

  test('int(min, max) returns inclusive integers and validates bounds', () => {
    const rng = createRng(101);
    const seen = new Set();
    for (let i = 0; i < 300; i++) {
      const v = rng.int(3, 7);
      assert.equal(Number.isInteger(v), true);
      assert.ok(v >= 3 && v <= 7);
      seen.add(v);
    }
    assert.deepEqual([...seen].sort((x, y) => x - y), [3, 4, 5, 6, 7]);
    assert.equal(rng.int(9, 9), 9);

    assert.throws(() => rng.int(10, 5), /min.*max|range/i);
    assert.throws(() => rng.int(1.5, 5), /integer/i);
    assert.throws(() => rng.int(1, Number.NaN), /integer/i);
  });

  test('bool(p) honors boundary probabilities and defaults to 0.5', () => {
    const rng = createRng(77);
    let trues = 0;
    for (let i = 0; i < 500; i++) {
      assert.equal(rng.bool(0), false);
      assert.equal(rng.bool(1), true);
      if (rng.bool()) trues++;
    }
    assert.ok(trues > 180 && trues < 320, `unexpected 0.5 proportion: ${trues}/500`);
  });

  test('pick(arr) selects elements and throws clearly on empty array', () => {
    const rng = createRng(55);
    const choices = ['a', 'b', 'c'];
    const picked = new Set(Array.from({ length: 100 }, () => rng.pick(choices)));
    assert.deepEqual([...picked].sort(), ['a', 'b', 'c']);

    assert.throws(() => rng.pick([]), /non-empty|empty/i);
    assert.throws(() => rng.pick(null), /array/i);
  });

  test('weighted(items) ignores non-positive weights, respects weight ratio, and throws when total <= 0', () => {
    const rng = createRng(999);
    const counts = { heavy: 0, light: 0, zero: 0, neg: 0 };
    const items = [
      { value: 'heavy', weight: 9 },
      { value: 'light', weight: 1 },
      { value: 'zero', weight: 0 },
      { value: 'neg', weight: -5 },
    ];
    for (let i = 0; i < 1000; i++) {
      counts[rng.weighted(items)]++;
    }
    assert.equal(counts.zero, 0);
    assert.equal(counts.neg, 0);
    assert.ok(counts.heavy > 800 && counts.light > 50, `unexpected weights: ${JSON.stringify(counts)}`);

    assert.throws(() => rng.weighted([]), /weight/i);
    assert.throws(() => rng.weighted([{ value: 'a', weight: 0 }, { value: 'b', weight: -1 }]), /weight/i);
  });

  test('shuffle(arr) returns a deterministic non-mutating Fisher-Yates permutation', () => {
    const source = [1, 2, 3, 4, 5, 6, 7, 8];
    const snapshot = source.slice();
    const s1 = createRng(42).shuffle(source);
    const s2 = createRng(42).shuffle(source);

    assert.deepEqual(source, snapshot, 'input array must not be mutated');
    assert.deepEqual(s1, s2);
    assert.notDeepEqual(s1, source);
    assert.deepEqual([...s1].sort((a, b) => a - b), source);
  });

  test('fork(label) is order-independent from parent consumption and matches hashSeed(seed:label)', () => {
    const rootClean = createRng(20261218);
    const rootConsumed = createRng(20261218);
    // Advance rootConsumed heavily (simulating --shuffle + earlier suites)
    rootConsumed.shuffle(['a', 'b', 'c', 'd', 'e']);
    for (let i = 0; i < 50; i++) rootConsumed.next();

    const childA = rootClean.fork('quotes');
    const childB = rootConsumed.fork('quotes');
    const childDirect = createRng(hashSeed('20261218:quotes'));

    assert.equal(childA.seed, childB.seed);
    assert.equal(childA.seed, childDirect.seed);
    assert.deepEqual(
      Array.from({ length: 10 }, () => childA.next()),
      Array.from({ length: 10 }, () => childB.next()),
    );
    assert.notEqual(rootClean.fork('quotes').seed, rootClean.fork('leads').seed);
  });
});

describe('domain payload generators', () => {
  const RUN_ID = 'URAND1';

  test('randomOrgPayload preserves UAT-<runId>- prefix and valid fields', () => {
    const p1 = randomOrgPayload(createRng(11), RUN_ID);
    const p2 = randomOrgPayload(createRng(11), RUN_ID);

    assert.ok(p1.name.startsWith(`UAT-${RUN_ID}-`));
    assert.equal(typeof p1.industry, 'string');
    assert.ok(p1.industry.length > 0);
    assert.equal(typeof p1.city, 'string');
    assert.ok(p1.city.length > 0);
    assert.match(p1.phone, /^\+1 \(555\) /);
    assert.equal(typeof p1.description, 'string');
    assert.equal(p1.industry, p2.industry);
    assert.equal(p1.city, p2.city);
    assert.equal(p1.phone, p2.phone);
  });

  test('randomContactPayload preserves UAT-<runId>- lastName and generates unique valid emails', () => {
    const p1 = randomContactPayload(createRng(12), RUN_ID);
    const p2 = randomContactPayload(createRng(12), RUN_ID);

    assert.ok(p1.firstName.length > 0);
    assert.ok(p1.lastName.startsWith(`UAT-${RUN_ID}-`));
    assert.match(p1.email, /^[^@\s]+@example\.com$/);
    assert.notEqual(p1.email, p2.email, 'consecutive contact emails must be unique');
    assert.ok(p1.jobTitle.length > 0);
    assert.equal(typeof p1.primary, 'boolean');
  });

  test('randomLeadPayload uses valid priorities and positive estimatedValue', () => {
    const rng = createRng(13);
    const validPriorities = new Set(['LOW', 'MEDIUM', 'HIGH', 'URGENT']);
    const seen = new Set();
    for (let i = 0; i < 40; i++) {
      const p = randomLeadPayload(rng, RUN_ID);
      assert.ok(p.title.startsWith(`UAT-${RUN_ID}-`));
      assert.ok(p.source.length > 0);
      assert.ok(validPriorities.has(p.priority), `unexpected priority: ${p.priority}`);
      assert.ok(typeof p.estimatedValue === 'number' && p.estimatedValue > 0);
      seen.add(p.priority);
    }
    assert.equal(seen.size, 4);
  });

  test('randomDealPayload preserves UAT-<runId>- name and positive amount', () => {
    const p = randomDealPayload(createRng(14), RUN_ID);
    assert.ok(p.name.startsWith(`UAT-${RUN_ID}-`));
    assert.ok(typeof p.amount === 'number' && p.amount > 0);
  });

  test('randomProductPayload uses real backend ProductType/ProductCategory enums and $15..$450 decimal listPrice', () => {
    const rng = createRng(15);
    const validTypes = new Set(['SAAS_FLAT_RATE', 'SAAS_USAGE_METERED', 'ONPREM_PERPETUAL']);
    const validCategories = new Set(['SUBSCRIPTION', 'LICENSE', 'SERVICES']);
    const seenTypes = new Set();
    const seenCats = new Set();
    for (let i = 0; i < 60; i++) {
      const p = randomProductPayload(rng, RUN_ID);
      assert.ok(p.sku.startsWith(`UAT-${RUN_ID}-`));
      assert.ok(p.name.startsWith(`UAT-${RUN_ID}-`));
      assert.ok(validTypes.has(p.productType), `invalid productType: ${p.productType}`);
      assert.ok(validCategories.has(p.category), `invalid category: ${p.category}`);
      assert.ok(p.listPrice >= 15 && p.listPrice <= 450, `listPrice out of range: ${p.listPrice}`);
      assert.equal(Number(p.listPrice.toFixed(2)), p.listPrice);
      assert.equal(p.currency, 'USD');
      seenTypes.add(p.productType);
      seenCats.add(p.category);
    }
    assert.equal(seenTypes.size, 3);
    assert.equal(seenCats.size, 3);
  });

  test('randomPricingCustomerPayload uses valid segment/region enums and supports overrides', () => {
    const rng = createRng(16);
    const validSegments = new Set(['STARTUP', 'SMB', 'MID_MARKET', 'ENTERPRISE', 'STRATEGIC']);
    const validRegions = new Set(['NA', 'EMEA', 'APAC', 'LATAM']);
    for (let i = 0; i < 30; i++) {
      const p = randomPricingCustomerPayload(rng, RUN_ID);
      assert.ok(p.externalId.startsWith(`UAT-${RUN_ID}-`));
      assert.ok(p.name.startsWith(`UAT-${RUN_ID}-`));
      assert.ok(validSegments.has(p.segment));
      assert.ok(validRegions.has(p.region));
      assert.ok(p.industry.length > 0);
    }
    const overridden = randomPricingCustomerPayload(rng, RUN_ID, { segment: 'ENTERPRISE', region: 'EMEA' });
    assert.equal(overridden.segment, 'ENTERPRISE');
    assert.equal(overridden.region, 'EMEA');
  });

  test('randomPriceBookPayload generates unique UAT-<runId>-R* regions with isDefault:false and supports overrides', () => {
    const rng = createRng(17);
    const p1 = randomPriceBookPayload(rng, RUN_ID);
    const p2 = randomPriceBookPayload(rng, RUN_ID);

    assert.ok(p1.name.startsWith(`UAT-${RUN_ID}-`));
    assert.ok(p1.region.startsWith(`UAT-${RUN_ID}-R`));
    assert.ok(p1.region.length <= 64);
    assert.notEqual(p1.region, p2.region, 'price book regions must be unique within a run');
    assert.equal(p1.currency, 'USD');
    assert.equal(p1.isDefault, false);

    const overridden = randomPriceBookPayload(rng, RUN_ID, { currency: 'EUR' });
    assert.equal(overridden.currency, 'EUR');
  });

  test('randomQuoteHeaderEdit picks valid duration, currency, and notes', () => {
    const rng = createRng(18);
    const validDurations = new Set([12, 24, 36]);
    const validCurrencies = new Set(['USD', 'EUR', 'GBP']);
    for (let i = 0; i < 30; i++) {
      const edit = randomQuoteHeaderEdit(rng);
      assert.ok(validDurations.has(edit.durationInMonths));
      assert.ok(validCurrencies.has(edit.currency));
      assert.equal(typeof edit.notes, 'string');
      assert.ok(edit.notes.length > 0);
    }
  });
});

describe('formatTranscript', () => {
  test('formats steps compactly and annotates mid-step reloads', () => {
    assert.equal(formatTranscript([]), '');
    assert.equal(
      formatTranscript([
        { step: 0, action: 'add-line', reloaded: false },
        { step: 1, action: 'edit-line', reloaded: false },
        { step: 2, action: 'reload', reloaded: false },
        { step: 3, action: 'calculate', reloaded: false },
      ]),
      '0:add-line -> 1:edit-line -> 2:reload -> 3:calculate',
    );
    assert.equal(
      formatTranscript([
        { step: 0, action: 'add-line', reloaded: true },
        { step: 1, action: 'calculate', reloaded: false },
      ]),
      '0:add-line+reload -> 1:calculate',
    );
  });
});

describe('runStateMachineWalk', () => {
  test('walks deterministically with weighted actions, reload hook, and invariant checks', async () => {
    const makeWalk = () => {
      const invariantCalls = [];
      const reloadCalls = [];
      const actions = [
        {
          name: 'add-line',
          weight: (s) => (s.lines < 2 ? 4 : 1),
          canRun: (s) => s.lines < 4,
          async run(s) {
            s.lines += 1;
            return `lines=${s.lines}`;
          },
        },
        {
          name: 'remove-line',
          weight: 2,
          allowReload: false,
          canRun: (s) => s.lines > 0,
          async run(s) {
            s.lines -= 1;
            return `lines=${s.lines}`;
          },
        },
      ];
      return {
        invariantCalls,
        reloadCalls,
        promise: runStateMachineWalk({
          rng: createRng(20261218),
          suiteId: 'quotes-random',
          seed: 20261218,
          steps: 8,
          initialState: { lines: 0 },
          actions,
          reloadChance: 1,
          async reload(s) {
            reloadCalls.push(s.lines);
          },
          async assertInvariants(s, meta) {
            invariantCalls.push({ lines: s.lines, ...meta });
            assert.ok(s.lines >= 0);
          },
        }),
      };
    };

    const run1 = makeWalk();
    const res1 = await run1.promise;
    const run2 = makeWalk();
    const res2 = await run2.promise;

    assert.equal(res1.transcript.length, 8);
    assert.deepEqual(res1.state, res2.state);
    assert.equal(res1.summary, res2.summary);
    assert.deepEqual(
      res1.transcript.map(({ step, action, summary, reloaded }) => ({ step, action, summary, reloaded })),
      res2.transcript.map(({ step, action, summary, reloaded }) => ({ step, action, summary, reloaded })),
    );
    // allowReload: false on remove-line must suppress reload even when reloadChance === 1
    for (const entry of res1.transcript) {
      assert.equal(typeof entry.durationMs, 'number');
      if (entry.action === 'remove-line') assert.equal(entry.reloaded, false);
      if (entry.action === 'add-line') assert.equal(entry.reloaded, true);
    }
    assert.equal(run1.invariantCalls.length, 8);
  });

  test('stops cleanly when no action is eligible', async () => {
    const res = await runStateMachineWalk({
      rng: createRng(7),
      suiteId: 'halt-test',
      seed: 7,
      steps: 10,
      initialState: { done: false },
      actions: [
        {
          name: 'finish',
          canRun: (s) => !s.done,
          async run(s) {
            s.done = true;
            return 'done';
          },
        },
      ],
      async assertInvariants() {},
    });

    assert.equal(res.transcript.length, 1);
    assert.equal(res.summary, '0:finish');
    assert.equal(res.state.done, true);
  });

  test('wraps action, reload, and invariant errors with seed, step, transcript, and replay command', async () => {
    await assert.rejects(
      () => runStateMachineWalk({
        rng: createRng(12345),
        suiteId: 'crm-random',
        seed: 12345,
        steps: 5,
        initialState: { n: 0 },
        actions: [
          {
            name: 'bump',
            canRun: () => true,
            async run(s) {
              s.n += 1;
              if (s.n === 3) throw new Error('boom on third');
              return `n=${s.n}`;
            },
          },
        ],
        async assertInvariants() {},
      }),
      (err) => {
        assert.ok(err instanceof Error);
        assert.ok(!(err instanceof Defect));
        assert.ok(!(err instanceof Outcome));
        assert.ok(err.message.includes('[seed=12345] step=2 (bump): boom on third'));
        assert.ok(err.message.includes('transcript: 0:bump -> 1:bump'));
        assert.ok(err.message.includes('replay: node e2e/uat-full.mjs --suite crm-random --seed 12345'));
        return true;
      },
    );

    // Reload error
    await assert.rejects(
      () => runStateMachineWalk({
        rng: createRng(88),
        suiteId: 'reload-fail',
        seed: 88,
        steps: 2,
        initialState: {},
        reloadChance: 1,
        actions: [{ name: 'step-a', canRun: () => true, async run() {} }],
        async reload() {
          throw new Error('page crashed during reload');
        },
        async assertInvariants() {},
      }),
      /\[seed=88\] step=0 \(step-a\): page crashed during reload.*replay: node e2e\/uat-full\.mjs --suite reload-fail --seed 88/,
    );
  });

  test('preserves Defect and Outcome error classes on failure', async () => {
    await assert.rejects(
      () => runStateMachineWalk({
        rng: createRng(501),
        suiteId: 'defect-suite',
        seed: 501,
        steps: 3,
        initialState: {},
        actions: [{ name: 'check-bug', canRun: () => true, async run() {} }],
        async assertInvariants() {
          throw defect('totals drifted');
        },
      }),
      (err) => {
        assert.ok(err instanceof Defect, 'must preserve Defect class');
        assert.ok(err.message.includes('[seed=501] step=0 (check-bug): totals drifted'));
        assert.ok(err.message.includes('replay: node e2e/uat-full.mjs --suite defect-suite --seed 501'));
        return true;
      },
    );

    await assert.rejects(
      () => runStateMachineWalk({
        rng: createRng(502),
        suiteId: 'outcome-suite',
        seed: 502,
        steps: 3,
        initialState: {},
        actions: [
          {
            name: 'needs-quote',
            canRun: () => true,
            async run() {
              throw blocked('quote service down', { blockedBy: 'quote' });
            },
          },
        ],
        async assertInvariants() {},
      }),
      (err) => {
        assert.ok(err instanceof Outcome, 'must preserve Outcome class');
        assert.equal(err.kind, 'blocked');
        assert.deepEqual(err.extra, { blockedBy: 'quote' });
        assert.ok(err.message.includes('[seed=502] step=0 (needs-quote): quote service down'));
        assert.ok(err.message.includes('replay: node e2e/uat-full.mjs --suite outcome-suite --seed 502'));
        return true;
      },
    );
  });
});

describe('uat-full CLI option parsing', () => {
  test('preserves all existing CLI flags with 100% backward compatibility', () => {
    const opts = parseCliOptions(
      ['--suite', 'organizations,leads', '--only', 'organizations.crud', '--no-jev', '--strict', '--sweep', '--name', 'my-run'],
      {},
      () => 1700000000000,
    );

    assert.deepEqual(opts.onlySuites, ['organizations', 'leads']);
    assert.deepEqual(opts.onlyChecks, ['organizations.crud']);
    assert.equal(opts.useJev, false);
    assert.equal(opts.strict, true);
    assert.equal(opts.isSweep, true);
    assert.equal(opts.reportName, 'my-run');
    assert.equal(opts.walkSteps, undefined);
    assert.equal(opts.useShuffle, false);
    assert.equal(opts.useRandom, true);
    assert.equal(opts.allowImmutable, false);
    assert.equal(opts.seed, 1700000000000 >>> 0);
  });

  test('parses --seed, UAT_SEED, --walk-steps, --shuffle, --no-random, --allow-immutable', () => {
    const fromCli = parseCliOptions(
      ['--seed', '20261218', '--walk-steps', '12', '--shuffle', '--no-random', '--allow-immutable'],
      { UAT_SEED: '99999' },
      () => 1,
    );
    assert.equal(fromCli.seed, 20261218);
    assert.equal(fromCli.walkSteps, 12);
    assert.equal(fromCli.useShuffle, true);
    assert.equal(fromCli.useRandom, false);
    assert.equal(fromCli.allowImmutable, true);
    assert.equal(fromCli.reportName, 'uat-full');
    assert.equal(fromCli.useJev, true);

    const fromEnv = parseCliOptions([], { UAT_SEED: 'friday-nightly' }, () => 1);
    assert.equal(fromEnv.seed, hashSeed('friday-nightly'));
  });

  test('rejects invalid --walk-steps values clearly', () => {
    for (const bad of ['0', '-5', 'abc', '3.5']) {
      assert.throws(() => parseCliOptions(['--walk-steps', bad], {}, () => 1), /walk-steps/i);
    }
  });
});
