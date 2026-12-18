/**
 * Unit tests for jev-lead-lifecycle suite.
 * Verifies that DRG-706's cross-flow "Start Quote Wizard" navigation button is withheld
 * alongside other out-of-scope actions so Jev evaluates only lead-lifecycle actions.
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import suite from './jev-lead-lifecycle.mjs';

const BUTTON_LABELS_BY_STATUS = {
  NEW: [
    'Go back to leads',
    'Mark Contacted',
    'Mark Lost',
    'Start Quote Wizard',
    'Edit',
    'Delete',
    'Collapse agent panel',
  ],
  CONTACTED: [
    'Go back to leads',
    'Qualify',
    'Mark Lost',
    'Start Quote Wizard',
    'Edit',
    'Delete',
    'Collapse agent panel',
  ],
  QUALIFIED: [
    'Go back to leads',
    'Convert to Deal',
    'Mark Lost',
    'Start Quote Wizard',
    'Edit',
    'Delete',
    'Collapse agent panel',
  ],
  CONVERTED: ['Go back to leads', 'Start Quote Wizard', 'Collapse agent panel'],
};

const DISPLAY_STATUS = {
  NEW: 'New',
  CONTACTED: 'Contacted',
  QUALIFIED: 'Qualified',
  CONVERTED: 'Converted',
};

function makeFakeElement(label) {
  return {
    disabled: false,
    getAttribute: () => null,
    getClientRects: () => [{ width: 80, height: 32 }],
    cloneNode: () => ({
      querySelectorAll: () => [],
      textContent: label,
    }),
  };
}

function createHarness({ splitConfidenceOnWizard = false } = {}) {
  const lead = { id: 42, title: 'UAT-unit-lead-1', status: 'NEW', convertedDealId: null };
  const tracked = [];
  const outcomes = [];
  const infos = [];
  const requests = [];
  const dialogListeners = [];

  const api = {
    async post(path, body) {
      assert.equal(path, '/api/v1/leads');
      lead.title = body.title;
      return { ...lead };
    },
    async get(path) {
      assert.equal(path, `/api/v1/leads/${lead.id}`);
      return { ...lead };
    },
    track(type, id, path) {
      tracked.push({ type, id, path });
    },
  };

  const page = {
    url: () => `http://localhost:4200/leads/${lead.id}`,
    async goto() {},
    async waitForLoadState() {},
    async waitForTimeout() {},
    keyboard: { async press() {} },
    once(event, handler) {
      if (event === 'dialog') dialogListeners.push(handler);
    },
    off(event, handler) {
      if (event !== 'dialog') return;
      const i = dialogListeners.indexOf(handler);
      if (i >= 0) dialogListeners.splice(i, 1);
    },
    getByRole(role) {
      if (role === 'heading') return { async waitFor() {} };
      if (role === 'dialog') return { async count() { return 0; } };
      return { async count() { return 0; } };
    },
    locator(selector) {
      if (selector === 'main .detail-header mat-chip') {
        return {
          first: () => ({
            async count() { return 1; },
            async innerText() { return DISPLAY_STATUS[lead.status]; },
          }),
        };
      }
      if (selector === 'main button, main [role="button"]') {
        const labels = () => BUTTON_LABELS_BY_STATUS[lead.status];
        return {
          async evaluateAll(fn) {
            return fn(labels().map(makeFakeElement));
          },
          nth(index) {
            return {
              async click() {
                const label = labels()[index];
                if (label === 'Mark Contacted') {
                  lead.status = 'CONTACTED';
                } else if (label === 'Qualify') {
                  lead.status = 'QUALIFIED';
                } else if (label === 'Convert to Deal') {
                  let accepted = false;
                  const handler = dialogListeners.shift();
                  if (handler) {
                    await handler({
                      type: () => 'confirm',
                      message: () => `Convert "${lead.title}" to a deal?`,
                      accept: async () => { accepted = true; },
                      dismiss: async () => {},
                    });
                  }
                  if (accepted) {
                    lead.status = 'CONVERTED';
                    lead.convertedDealId = 9001;
                  }
                }
              },
            };
          },
        };
      }
      // Spinners, menus, snackbars, overlays
      return {
        async count() { return 0; },
        async evaluateAll() { return []; },
        first: () => ({
          async count() { return 0; },
          async waitFor() {},
          async isVisible() { return false; },
        }),
      };
    },
  };

  const report = {
    pass: (id, detail) => outcomes.push({ kind: 'pass', id, detail }),
    fail: (id, detail) => outcomes.push({ kind: 'fail', id, detail }),
    inconclusive: (id, detail, extra) => outcomes.push({ kind: 'inconclusive', id, detail, extra }),
    blocked: (id, detail) => outcomes.push({ kind: 'blocked', id, detail }),
    gap: (id, detail) => outcomes.push({ kind: 'gap', id, detail }),
    info: (id, detail) => infos.push({ id, detail }),
  };

  const fetchMock = async (_url, init) => {
    const body = JSON.parse(init.body);
    const state = JSON.parse(body.state);
    const criteria = body.questions.next.criteria;
    requests.push({ state, criteria });

    const targetByStatus = { New: 'Mark Contacted', Contacted: 'Qualify', Qualified: 'Convert to Deal' };
    const want = targetByStatus[state.page.status];
    const entries = Object.entries(criteria);
    const chosenEntry = entries.find(([, desc]) => desc.includes(`"${want}"`));
    assert.ok(chosenEntry, `expected "${want}" to be offered for status ${state.page.status}`);
    const [choiceKey] = chosenEntry;
    const wizardEntry = entries.find(([, desc]) => desc.includes('"Start Quote Wizard"'));

    let confidence = 0.97;
    let probabilities;
    if (splitConfidenceOnWizard && state.page.status === 'New' && wizardEntry) {
      // Mirrors the live jev-uat.json split when Start Quote Wizard is offered on a New lead.
      confidence = 0.86;
      probabilities = Object.fromEntries(entries.map(([k]) => {
        if (k === choiceKey) return [k, 0.89];
        if (k === wizardEntry[0]) return [k, 0.1];
        if (k === 'stop') return [k, 0.01];
        return [k, 0];
      }));
    } else {
      const rest = entries.length > 1 ? (1 - confidence) / (entries.length - 1) : 0;
      probabilities = Object.fromEntries(entries.map(([k]) => [k, k === choiceKey ? confidence : rest]));
    }

    return {
      ok: true,
      async json() {
        return {
          answers: {
            next: { type: 'choice', choice: choiceKey, confidence, probabilities },
            done: { type: 'noul', noul: 0.02 },
          },
          usage: { input_tokens: 100, output_tokens: 20, cost: 0.00001 },
        };
      },
    };
  };

  const ctx = {
    page,
    api,
    report,
    runId: 'unit',
    jev: async () => ({ transport: 'openrouter', model: 'typesafe/jev-1.13', minConfidence: 0.9 }),
  };

  return { ctx, outcomes, infos, requests, tracked, fetchMock };
}

async function runWithMockFetch(fetchMock, fn) {
  const prevFetch = globalThis.fetch;
  const prevKey = process.env.OPENROUTER_API_KEY;
  globalThis.fetch = fetchMock;
  process.env.OPENROUTER_API_KEY = 'unit-test-placeholder-key';
  try {
    return await fn();
  } finally {
    globalThis.fetch = prevFetch;
    if (prevKey === undefined) delete process.env.OPENROUTER_API_KEY;
    else process.env.OPENROUTER_API_KEY = prevKey;
  }
}

test('jev-lead-lifecycle withholds Start Quote Wizard so Jev only evaluates lead lifecycle actions', async () => {
  const h = createHarness({ splitConfidenceOnWizard: true });
  await runWithMockFetch(h.fetchMock, () => suite.run(h.ctx));

  assert.equal(h.outcomes.length, 1);
  assert.equal(h.outcomes[0].kind, 'pass', `expected pass, got ${h.outcomes[0].kind}: ${h.outcomes[0].detail}`);
  assert.equal(h.requests.length, 3);

  const offeredAcrossSteps = h.requests.flatMap((r) => [
    ...r.state.page.buttons,
    ...Object.values(r.criteria),
  ]);
  for (const label of offeredAcrossSteps) {
    assert.doesNotMatch(label, /Start Quote Wizard/i, 'Start Quote Wizard must not be offered to Jev');
    assert.doesNotMatch(label, /Mark Lost|Delete|Go back/i, 'forbidden/chrome buttons must stay withheld');
  }

  assert.deepEqual(
    h.tracked.map((t) => `${t.type}:${t.id}`),
    ['lead:42', 'deal:9001'],
  );
});
