/**
 * Seedable PRNG, domain payload generators, and model-based state-machine walker
 * for deterministic, replayable randomized UAT suites.
 *
 * Zero external dependencies. Every entity generator preserves the `UAT-<runId>-`
 * prefix via `uniqueName(runId, label)` so search assertions and `--sweep` remain safe.
 */
import { uniqueName } from '../fixtures.mjs';
import { Defect, Outcome } from '../../lib/health.mjs';

const FNV_OFFSET_BASIS = 0x811c9dc5;
const FNV_PRIME = 0x01000193;

const INDUSTRIES = [
  'Technology',
  'Healthcare',
  'Finance',
  'Education',
  'Manufacturing',
  'Retail',
  'Consulting',
  'Media',
  'Energy',
  'Telecommunications',
];

const CITIES = [
  'Austin',
  'Denver',
  'Seattle',
  'Boston',
  'Chicago',
  'Atlanta',
  'Portland',
  'Miami',
  'Minneapolis',
  'Raleigh',
];

const FIRST_NAMES = [
  'Avery',
  'Jordan',
  'Morgan',
  'Casey',
  'Riley',
  'Quinn',
  'Taylor',
  'Skyler',
  'Parker',
  'Rowan',
];

const JOB_TITLES = [
  'VP of Sales',
  'Director of Operations',
  'Account Executive',
  'Procurement Lead',
  'Solutions Architect',
  'Revenue Operations Manager',
];

const LEAD_SOURCES = ['Website', 'Referral', 'Conference', 'Partner', 'Outbound', 'Webinar'];
const LEAD_PRIORITIES = ['LOW', 'MEDIUM', 'HIGH', 'URGENT'];

// Verified against backend ProductType and ProductCategory enums (product-service & pricing-service).
const PRODUCT_TYPES = ['SAAS_FLAT_RATE', 'SAAS_USAGE_METERED', 'ONPREM_PERPETUAL'];
const PRODUCT_CATEGORIES = ['SUBSCRIPTION', 'LICENSE', 'SERVICES'];

const PRICING_SEGMENTS = ['STARTUP', 'SMB', 'MID_MARKET', 'ENTERPRISE', 'STRATEGIC'];
const PRICING_REGIONS = ['NA', 'EMEA', 'APAC', 'LATAM'];

const QUOTE_DURATIONS = [12, 24, 36];
const QUOTE_CURRENCIES = ['USD', 'EUR', 'GBP'];
const QUOTE_NOTE_TAGS = ['standard-terms', 'annual-review', 'ramp-check', 'partner-deal', 'multi-year'];

/**
 * Normalize any number or string seed to an unsigned 32-bit integer using FNV-1a.
 * Integer numbers and base-10 integer strings normalize directly via `>>> 0` so
 * `--seed <uint32>` replay commands are idempotent.
 *
 * @param {number|string} input
 * @returns {number} Unsigned 32-bit integer.
 */
export function hashSeed(input) {
  if (typeof input === 'number' && Number.isInteger(input)) {
    return input >>> 0;
  }
  const str = String(input ?? '');
  const trimmed = str.trim();
  if (/^-?\d+$/.test(trimmed)) {
    const num = Number(trimmed);
    if (Number.isSafeInteger(num)) {
      return num >>> 0;
    }
  }
  let hash = FNV_OFFSET_BASIS;
  for (let i = 0; i < str.length; i++) {
    hash ^= str.charCodeAt(i);
    hash = Math.imul(hash, FNV_PRIME);
  }
  return hash >>> 0;
}

/**
 * Create a deterministic Mulberry32 PRNG instance.
 *
 * @param {number|string} seed
 */
export function createRng(seed) {
  const numericSeed = hashSeed(seed);
  let state = numericSeed;

  /** @returns {number} Float in `[0, 1)`. */
  function next() {
    state = (state + 0x6d2b79f5) | 0;
    let t = Math.imul(state ^ (state >>> 15), 1 | state);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  }

  /**
   * Inclusive integer in `[min, max]`.
   * @param {number} min
   * @param {number} max
   * @returns {number}
   */
  function int(min, max) {
    if (!Number.isInteger(min) || !Number.isInteger(max)) {
      throw new RangeError(`int(min, max) requires integer bounds (got min=${min}, max=${max})`);
    }
    if (min > max) {
      throw new RangeError(`int(min, max) requires min <= max (got min=${min}, max=${max})`);
    }
    return min + Math.floor(next() * (max - min + 1));
  }

  /**
   * Bernoulli trial returning true with probability `p`.
   * @param {number} [p=0.5]
   * @returns {boolean}
   */
  function bool(p = 0.5) {
    if (typeof p !== 'number' || Number.isNaN(p)) {
      throw new RangeError(`bool(p) requires a numeric probability (got ${p})`);
    }
    return next() < p;
  }

  /**
   * Pick a uniformly random element from a non-empty array.
   * @template T
   * @param {readonly T[]} arr
   * @returns {T}
   */
  function pick(arr) {
    if (!Array.isArray(arr)) {
      throw new TypeError('pick(arr) requires an array');
    }
    if (arr.length === 0) {
      throw new Error('pick(arr) requires a non-empty array');
    }
    return arr[Math.floor(next() * arr.length)];
  }

  /**
   * Pick a value from `[{ value, weight }]`, ignoring items with `weight <= 0`.
   * @template T
   * @param {readonly { value: T, weight: number }[]} items
   * @returns {T}
   */
  function weighted(items) {
    if (!Array.isArray(items)) {
      throw new TypeError('weighted(items) requires an array');
    }
    const positive = items.filter(
      (item) => item && typeof item.weight === 'number' && Number.isFinite(item.weight) && item.weight > 0,
    );
    const total = positive.reduce((sum, item) => sum + item.weight, 0);
    if (positive.length === 0 || total <= 0) {
      throw new Error('weighted(items) requires at least one item with positive weight');
    }
    let threshold = next() * total;
    for (const item of positive) {
      threshold -= item.weight;
      if (threshold < 0) return item.value;
    }
    return positive[positive.length - 1].value;
  }

  /**
   * Non-mutating Fisher-Yates shuffled copy of `arr`.
   * @template T
   * @param {readonly T[]} arr
   * @returns {T[]}
   */
  function shuffle(arr) {
    if (!Array.isArray(arr)) {
      throw new TypeError('shuffle(arr) requires an array');
    }
    const copy = arr.slice();
    for (let i = copy.length - 1; i > 0; i--) {
      const j = Math.floor(next() * (i + 1));
      [copy[i], copy[j]] = [copy[j], copy[i]];
    }
    return copy;
  }

  /**
   * Derive an isolated, order-independent child RNG from this RNG's initial seed and `label`.
   * @param {string} label
   */
  function fork(label) {
    return createRng(hashSeed(`${numericSeed}:${label}`));
  }

  return {
    seed: numericSeed,
    next,
    int,
    bool,
    pick,
    weighted,
    shuffle,
    fork,
  };
}

/** @param {ReturnType<typeof createRng>} rng @param {string} runId */
export function randomOrgPayload(rng, runId) {
  const name = uniqueName(runId, 'org');
  const industry = rng.pick(INDUSTRIES);
  const city = rng.pick(CITIES);
  const line = String(rng.int(1000, 9999));
  const exchange = String(rng.int(100, 199));
  return {
    name,
    industry,
    city,
    phone: `+1 (555) ${exchange}-${line}`,
    description: `Randomized UAT account in ${city} (${industry})`,
  };
}

/** @param {ReturnType<typeof createRng>} rng @param {string} runId */
export function randomContactPayload(rng, runId) {
  const firstName = rng.pick(FIRST_NAMES);
  const lastName = uniqueName(runId, 'contact');
  const email = `${firstName.toLowerCase()}.${lastName.toLowerCase()}@example.com`;
  const jobTitle = rng.pick(JOB_TITLES);
  const primary = rng.bool(0.3);
  return {
    firstName,
    lastName,
    email,
    jobTitle,
    primary,
  };
}

/** @param {ReturnType<typeof createRng>} rng @param {string} runId */
export function randomLeadPayload(rng, runId) {
  return {
    title: uniqueName(runId, 'lead'),
    source: rng.pick(LEAD_SOURCES),
    priority: rng.pick(LEAD_PRIORITIES),
    estimatedValue: rng.int(5, 250) * 100,
  };
}

/** @param {ReturnType<typeof createRng>} rng @param {string} runId */
export function randomDealPayload(rng, runId) {
  return {
    name: uniqueName(runId, 'deal'),
    amount: rng.int(10, 500) * 100,
  };
}

/** @param {ReturnType<typeof createRng>} rng @param {string} runId */
export function randomProductPayload(rng, runId) {
  const sku = uniqueName(runId, 'sku');
  const name = uniqueName(runId, 'product');
  const productType = rng.pick(PRODUCT_TYPES);
  const category = rng.pick(PRODUCT_CATEGORIES);
  const listPrice = rng.int(1500, 45000) / 100;
  return {
    sku,
    name,
    productType,
    category,
    listPrice,
    currency: 'USD',
  };
}

/**
 * @param {ReturnType<typeof createRng>} rng
 * @param {string} runId
 * @param {Record<string, unknown>} [overrides]
 */
export function randomPricingCustomerPayload(rng, runId, overrides = {}) {
  const externalId = uniqueName(runId, 'pcust');
  return {
    externalId,
    name: externalId,
    segment: rng.pick(PRICING_SEGMENTS),
    region: rng.pick(PRICING_REGIONS),
    industry: rng.pick(INDUSTRIES),
    ...overrides,
  };
}

/**
 * @param {ReturnType<typeof createRng>} rng
 * @param {string} runId
 * @param {Record<string, unknown>} [overrides]
 */
export function randomPriceBookPayload(rng, runId, overrides = {}) {
  const name = uniqueName(runId, 'pbook');
  const seq = name.slice(name.lastIndexOf('-') + 1);
  const region = `UAT-${runId}-R${seq}-${rng.int(100, 999)}`;
  return {
    name,
    region,
    currency: 'USD',
    isDefault: false,
    ...overrides,
  };
}

/** @param {ReturnType<typeof createRng>} rng */
export function randomQuoteHeaderEdit(rng) {
  return {
    durationInMonths: rng.pick(QUOTE_DURATIONS),
    currency: rng.pick(QUOTE_CURRENCIES),
    notes: `UAT randomized header edit #${rng.int(1000, 9999)} (${rng.pick(QUOTE_NOTE_TAGS)})`,
  };
}

/**
 * Format a state-machine walk transcript compactly for logs and error replay messages.
 *
 * @param {readonly { step: number, action: string, reloaded?: boolean }[]} transcript
 * @returns {string}
 */
export function formatTranscript(transcript) {
  if (!Array.isArray(transcript) || transcript.length === 0) return '';
  return transcript
    .map((entry) => `${entry.step}:${entry.action}${entry.reloaded ? '+reload' : ''}`)
    .join(' -> ');
}

function wrapWalkError(err, { seed, step, actionName, transcript, suiteId }) {
  const origMsg = String(err?.message ?? err);
  const history = formatTranscript(transcript) || '(none)';
  const message =
    `[seed=${seed}] step=${step} (${actionName}): ${origMsg}`
    + ` | transcript: ${history}`
    + ` | replay: node e2e/uat-full.mjs --suite ${suiteId} --seed ${seed}`;

  if (err instanceof Defect) {
    const wrapped = new Defect(message);
    wrapped.cause = err;
    return wrapped;
  }
  if (err instanceof Outcome) {
    const wrapped = new Outcome(err.kind, message, err.extra);
    wrapped.cause = err;
    return wrapped;
  }
  return new Error(message, { cause: err });
}

/**
 * Execute a deterministic, weighted model-based state-machine walk.
 *
 * @template S
 * @param {object} options
 * @param {ReturnType<typeof createRng>} options.rng
 * @param {string} options.suiteId
 * @param {number} [options.seed]
 * @param {number} options.steps
 * @param {S} options.initialState
 * @param {readonly {
 *   name: string,
 *   canRun?: (state: S) => unknown,
 *   weight?: number | ((state: S) => number),
 *   allowReload?: boolean,
 *   run: (state: S, rng: ReturnType<typeof createRng>) => Promise<string|void>|string|void,
 * }[]} options.actions
 * @param {(state: S, meta: { step: number, action: string, reloaded: boolean }) => Promise<void>|void} [options.assertInvariants]
 * @param {(state: S) => Promise<void>|void} [options.reload]
 * @param {number} [options.reloadChance=0.2]
 * @returns {Promise<{
 *   state: S,
 *   transcript: { step: number, action: string, summary: string, reloaded: boolean, durationMs: number }[],
 *   summary: string,
 * }>}
 */
export async function runStateMachineWalk({
  rng,
  suiteId,
  seed = rng?.seed,
  steps,
  initialState,
  actions,
  assertInvariants,
  reload,
  reloadChance = 0.2,
}) {
  const state = initialState;
  const transcript = [];

  for (let step = 0; step < steps; step++) {
    const eligible = actions.filter((action) => !action.canRun || Boolean(action.canRun(state)));
    if (eligible.length === 0) break;

    const action = rng.weighted(
      eligible.map((a) => ({
        value: a,
        weight: typeof a.weight === 'function' ? a.weight(state) : (a.weight ?? 1),
      })),
    );

    const startedAt = Date.now();
    let reloaded = false;
    try {
      const summary = await action.run(state, rng);
      if (reload && action.allowReload !== false && rng.bool(reloadChance)) {
        await reload(state);
        reloaded = true;
      }
      if (assertInvariants) {
        await assertInvariants(state, { step, action: action.name, reloaded });
      }
      transcript.push({
        step,
        action: action.name,
        summary: summary ?? '',
        reloaded,
        durationMs: Date.now() - startedAt,
      });
    } catch (err) {
      throw wrapWalkError(err, {
        seed,
        step,
        actionName: action.name,
        transcript,
        suiteId,
      });
    }
  }

  return {
    state,
    transcript,
    summary: formatTranscript(transcript),
  };
}
