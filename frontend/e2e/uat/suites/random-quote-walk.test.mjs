import { describe, test } from 'node:test';
import assert from 'node:assert/strict';
import { createRng, runStateMachineWalk, formatTranscript } from '../lib/random.mjs';
import suite, {
  SAFE_APPROVAL_BRANCHES,
  IMMUTABLE_APPROVAL_BRANCHES,
  DRAFT_ACTION_WEIGHTS,
  buildDraftActions,
  selectApprovalBranch,
  getApprovalBranchSteps,
  verifyQuoteMatchesModel,
  buildIsolatedRegion,
} from './random-quote-walk.mjs';

describe('random-quote-walk suite contract', () => {
  test('exports expected suite metadata and run function', () => {
    assert.equal(suite.id, 'random-quote-walk');
    assert.equal(suite.backend, 'quote');
    assert.equal(suite.random, true);
    assert.equal(typeof suite.run, 'function');
  });
});

describe('buildDraftActions', () => {
  const actionMap = (handlers = {}) =>
    Object.fromEntries(buildDraftActions(handlers).map((action) => [action.name, action]));

  test('declares all 6 draft actions with positive weights', () => {
    const actions = buildDraftActions();
    assert.deepEqual(
      actions.map((a) => a.name),
      ['add-line', 'edit-line', 'remove-line', 'edit-header', 'calculate', 'generate-document'],
    );
    for (const action of actions) {
      assert.ok(typeof action.weight === 'number' && action.weight > 0, `${action.name} weight must be positive`);
      assert.equal(action.weight, DRAFT_ACTION_WEIGHTS[action.name]);
      assert.equal(typeof action.canRun, 'function');
      assert.equal(typeof action.run, 'function');
    }
  });

  test('enforces exact line-count eligibility predicates', () => {
    const byName = actionMap();

    const s0 = { status: 'DRAFT', lines: [] };
    assert.equal(byName['add-line'].canRun(s0), true);
    assert.equal(byName['edit-line'].canRun(s0), false);
    assert.equal(byName['remove-line'].canRun(s0), false);
    assert.equal(byName['calculate'].canRun(s0), false);
    assert.equal(byName['edit-header'].canRun(s0), true);
    assert.equal(byName['generate-document'].canRun(s0), true);

    const s1 = { status: 'DRAFT', lines: [{ id: 1 }] };
    assert.equal(byName['add-line'].canRun(s1), true);
    assert.equal(byName['edit-line'].canRun(s1), true);
    assert.equal(byName['remove-line'].canRun(s1), false);
    assert.equal(byName['calculate'].canRun(s1), true);

    const s2 = { status: 'DRAFT', lines: [{ id: 1 }, { id: 2 }] };
    assert.equal(byName['add-line'].canRun(s2), true);
    assert.equal(byName['edit-line'].canRun(s2), true);
    assert.equal(byName['remove-line'].canRun(s2), true);
    assert.equal(byName['calculate'].canRun(s2), true);

    const s4 = { status: 'DRAFT', lines: [{ id: 1 }, { id: 2 }, { id: 3 }, { id: 4 }] };
    assert.equal(byName['add-line'].canRun(s4), true);
    assert.equal(byName['remove-line'].canRun(s4), true);

    const s5 = { status: 'DRAFT', lines: [{ id: 1 }, { id: 2 }, { id: 3 }, { id: 4 }, { id: 5 }] };
    assert.equal(byName['add-line'].canRun(s5), false);
    assert.equal(byName['edit-line'].canRun(s5), true);
    assert.equal(byName['remove-line'].canRun(s5), true);
    assert.equal(byName['calculate'].canRun(s5), true);
  });

  test('gates edit-header when quote status is non-editable', () => {
    const byName = actionMap();
    assert.equal(byName['edit-header'].canRun({ status: 'DRAFT', lines: [{ id: 1 }] }), true);
    assert.equal(byName['edit-header'].canRun({ status: 'REJECTED', lines: [{ id: 1 }] }), true);
    assert.equal(byName['edit-header'].canRun({ status: 'CANCELLED', lines: [{ id: 1 }] }), false);
    assert.equal(byName['edit-header'].canRun({ status: 'ACCEPTED', lines: [{ id: 1 }] }), false);
  });

  test('delegates run() to camelCase or kebab-case handlers', async () => {
    const called = [];
    const camel = actionMap({
      addLine: (s) => { called.push(`add:${s.lines.length}`); return 'added'; },
      editLine: () => { called.push('edit'); return 'edited'; },
      removeLine: () => { called.push('remove'); return 'removed'; },
      editHeader: () => { called.push('header'); return 'header-saved'; },
      calculate: () => { called.push('calc'); return 'calculated'; },
      generateDocument: () => { called.push('doc'); return 'doc-generated'; },
    });
    const dummyState = { status: 'DRAFT', lines: [{ id: 1 }, { id: 2 }] };
    const rng = createRng(7);
    assert.equal(await camel['add-line'].run(dummyState, rng), 'added');
    assert.equal(await camel['edit-line'].run(dummyState, rng), 'edited');
    assert.equal(await camel['remove-line'].run(dummyState, rng), 'removed');
    assert.equal(await camel['edit-header'].run(dummyState, rng), 'header-saved');
    assert.equal(await camel['calculate'].run(dummyState, rng), 'calculated');
    assert.equal(await camel['generate-document'].run(dummyState, rng), 'doc-generated');
    assert.deepEqual(called, ['add:2', 'edit', 'remove', 'header', 'calc', 'doc']);

    const kebab = actionMap({
      'add-line': () => 'kebab-add',
      'generate-document': () => 'kebab-doc',
    });
    assert.equal(await kebab['add-line'].run(dummyState, rng), 'kebab-add');
    assert.equal(await kebab['generate-document'].run(dummyState, rng), 'kebab-doc');
  });

  test('stays within [1, 5] lines over a 25-step walk and replays deterministically', async () => {
    const runMockWalk = async (seed) => {
      let nextLineId = 2;
      const actions = buildDraftActions({
        addLine: (state, rng) => {
          state.lines.push({ id: nextLineId++, quantity: rng.int(1, 5), listPrice: 50 });
          return `lines=${state.lines.length}`;
        },
        editLine: (state, rng) => {
          const idx = rng.int(0, state.lines.length - 1);
          state.lines[idx].quantity = rng.int(1, 8);
          return `edit#${idx}`;
        },
        removeLine: (state, rng) => {
          const idx = rng.int(0, state.lines.length - 1);
          state.lines.splice(idx, 1);
          return `lines=${state.lines.length}`;
        },
        editHeader: (state, rng) => {
          state.durationInMonths = rng.pick([12, 24, 36]);
          return `dur=${state.durationInMonths}`;
        },
        calculate: (state) => {
          state.calculated = true;
          return 'calc';
        },
        generateDocument: (state) => {
          state.documentsCount += 1;
          return `docs=${state.documentsCount}`;
        },
      });

      return runStateMachineWalk({
        rng: createRng(seed).fork('draft-walk'),
        suiteId: 'random-quote-walk',
        seed,
        steps: 25,
        initialState: {
          status: 'DRAFT',
          durationInMonths: 12,
          calculated: false,
          documentsCount: 0,
          lines: [{ id: 1, quantity: 2, listPrice: 50 }],
        },
        actions,
        reload: async () => {},
        reloadChance: 0.25,
        assertInvariants: (state) => {
          assert.ok(state.lines.length >= 1 && state.lines.length <= 5, `line count out of bounds: ${state.lines.length}`);
        },
      });
    };

    const runA1 = await runMockWalk(20261218);
    const runA2 = await runMockWalk(20261218);
    const runB = await runMockWalk(991122);

    assert.equal(formatTranscript(runA1.transcript), formatTranscript(runA2.transcript));
    assert.notEqual(formatTranscript(runA1.transcript), formatTranscript(runB.transcript));
    assert.equal(runA1.transcript.length, 25);
  });
});

describe('selectApprovalBranch & getApprovalBranchSteps', () => {
  test('default pool excludes approve-send-accept and covers all 3 teardown-safe branches', () => {
    assert.deepEqual(SAFE_APPROVAL_BRANCHES, [
      'reject-reedit-expire',
      'approve-send-clone-expire',
      'draft-cancel',
    ]);
    const rng = createRng(20261218);
    const seen = new Set();
    for (let i = 0; i < 300; i++) {
      const branch = selectApprovalBranch(rng);
      assert.ok(SAFE_APPROVAL_BRANCHES.includes(branch), `unexpected default branch: ${branch}`);
      assert.notEqual(branch, 'approve-send-accept');
      seen.add(branch);
    }
    assert.equal(seen.size, 3);
  });

  test('allowImmutable: true includes approve-send-accept in the branch pool', () => {
    assert.ok(IMMUTABLE_APPROVAL_BRANCHES.includes('approve-send-accept'));
    const rng = createRng(991122);
    const seen = new Set();
    for (let i = 0; i < 400; i++) {
      const branch = selectApprovalBranch(rng, { allowImmutable: true });
      assert.ok(IMMUTABLE_APPROVAL_BRANCHES.includes(branch), `unexpected immutable branch: ${branch}`);
      seen.add(branch);
    }
    assert.equal(seen.size, 4);
    assert.equal(seen.has('approve-send-accept'), true);
  });

  test('selectApprovalBranch is deterministic for identical seeds', () => {
    const a = selectApprovalBranch(createRng(20261218).fork('approval-branch-walk'));
    const b = selectApprovalBranch(createRng(20261218).fork('approval-branch-walk'));
    assert.equal(a, b);
  });

  test('getApprovalBranchSteps returns expected terminal statuses for every branch', () => {
    const rejectPlan = getApprovalBranchSteps('reject-reedit-expire');
    assert.equal(rejectPlan[0].name, 'submit');
    assert.equal(rejectPlan[1].name, 'reject');
    assert.equal(rejectPlan[1].expectedStatus, 'DRAFT');
    assert.equal(rejectPlan.at(-1).expectedStatus, 'EXPIRED');

    const clonePlan = getApprovalBranchSteps('approve-send-clone-expire');
    assert.ok(clonePlan.some((s) => s.name === 'clone'));
    assert.equal(clonePlan.at(-1).expectedStatus, 'EXPIRED');

    const cancelPlan = getApprovalBranchSteps('draft-cancel');
    assert.equal(cancelPlan.at(-1).expectedStatus, 'CANCELLED');

    const acceptPlan = getApprovalBranchSteps('approve-send-accept');
    assert.equal(acceptPlan.at(-1).expectedStatus, 'ACCEPTED');

    assert.throws(() => getApprovalBranchSteps('unknown-branch'), /unknown approval branch/i);
  });
});

describe('verifyQuoteMatchesModel', () => {
  const baseDto = () => ({
    id: 42,
    status: 'DRAFT',
    currency: 'USD',
    durationInMonths: 24,
    notes: 'initial note',
    totalAmount: 250,
    lineItems: [
      { id: 101, productExternalId: '10', productName: 'Prod A', quantity: 2, listPrice: 50, discountAmount: 0, extendedAmount: 100 },
      { id: 102, productExternalId: '20', productName: 'Prod B', quantity: 3, listPrice: 50, discountAmount: 0, extendedAmount: 150 },
    ],
  });

  const baseModel = () => ({
    status: 'DRAFT',
    currency: 'USD',
    durationInMonths: 24,
    notes: 'initial note',
    calculated: false,
    lines: [
      { id: 101, productExternalId: '10', productName: 'Prod A', quantity: 2, listPrice: 50 },
      { id: 102, productExternalId: '20', productName: 'Prod B', quantity: 3, listPrice: 50 },
    ],
  });

  test('passes when DTO matches draft reference model', () => {
    const result = verifyQuoteMatchesModel(baseDto(), baseModel());
    assert.equal(result.ok, true);
    assert.deepEqual(result.problems, []);
  });

  test('passes when DTO matches calculated model with discounted extended totals', () => {
    const dto = baseDto();
    dto.lineItems[0].listPrice = 60; // resolved from pricebook
    dto.lineItems[0].discountAmount = 12;
    dto.lineItems[0].extendedAmount = 108;
    dto.lineItems[1].extendedAmount = 150;
    dto.totalAmount = 258;

    const model = baseModel();
    model.calculated = true;
    model.lines[0].catalogListPrice = 60;
    model.lines[1].catalogListPrice = 50;
    const result = verifyQuoteMatchesModel(dto, model);
    assert.equal(result.ok, true, result.problems.join('; '));

    const badCatalogModel = baseModel();
    badCatalogModel.calculated = true;
    badCatalogModel.lines[0].catalogListPrice = 99;
    const badResult = verifyQuoteMatchesModel(dto, badCatalogModel);
    assert.equal(badResult.ok, false);
    assert.ok(badResult.problems.some((p) => /priced listPrice/i.test(p)));
  });

  test('reports status, currency, duration, and notes mismatches', () => {
    const dto = baseDto();
    dto.status = 'CANCELLED';
    dto.currency = 'EUR';
    dto.durationInMonths = 36;
    dto.notes = 'wrong note';

    const result = verifyQuoteMatchesModel(dto, baseModel());
    assert.equal(result.ok, false);
    assert.ok(result.problems.some((p) => /status/i.test(p)));
    assert.ok(result.problems.some((p) => /currency/i.test(p)));
    assert.ok(result.problems.some((p) => /duration/i.test(p)));
    assert.ok(result.problems.some((p) => /notes/i.test(p)));
  });

  test('reports line count and quantity mismatches', () => {
    const fewerDto = baseDto();
    fewerDto.lineItems.pop();
    const resCount = verifyQuoteMatchesModel(fewerDto, baseModel());
    assert.equal(resCount.ok, false);
    assert.ok(resCount.problems.some((p) => /line count/i.test(p)));

    const wrongQtyDto = baseDto();
    wrongQtyDto.lineItems[1].quantity = 9;
    const resQty = verifyQuoteMatchesModel(wrongQtyDto, baseModel());
    assert.equal(resQty.ok, false);
    assert.ok(resQty.problems.some((p) => /quantity/i.test(p)));
  });

  test('reports line extended total and quote totalAmount mismatches', () => {
    const badLineDto = baseDto();
    badLineDto.lineItems[0].extendedAmount = 999;
    const resLine = verifyQuoteMatchesModel(badLineDto, baseModel());
    assert.equal(resLine.ok, false);
    assert.ok(resLine.problems.some((p) => /extended/i.test(p)));

    const badTotalDto = baseDto();
    badTotalDto.totalAmount = 9999;
    const resTotal = verifyQuoteMatchesModel(badTotalDto, baseModel());
    assert.equal(resTotal.ok, false);
    assert.ok(resTotal.problems.some((p) => /totalAmount/i.test(p)));

    const zeroCalcDto = baseDto();
    zeroCalcDto.lineItems[0].extendedAmount = 0;
    zeroCalcDto.lineItems[1].extendedAmount = 0;
    zeroCalcDto.totalAmount = 0;
    const calcModel = baseModel();
    calcModel.calculated = true;
    const resCalc = verifyQuoteMatchesModel(zeroCalcDto, calcModel);
    assert.equal(resCalc.ok, false);
    assert.ok(resCalc.problems.some((p) => /totalAmount/i.test(p)));
  });

  test('rejects null or missing DTO cleanly', () => {
    const res = verifyQuoteMatchesModel(null, baseModel());
    assert.equal(res.ok, false);
    assert.ok(res.problems.length >= 1);
  });
});

describe('buildIsolatedRegion', () => {
  test('always returns a deterministic <= 20-char UAT-prefixed region code', () => {
    const r1 = buildIsolatedRegion('UMJBR123456', createRng(20261218));
    const r2 = buildIsolatedRegion('UMJBR123456', createRng(20261218));
    assert.equal(r1, r2);
    assert.ok(r1.startsWith('UAT-'));
    assert.ok(r1.length <= 20, `region "${r1}" exceeded 20 chars (${r1.length})`);
  });
});
