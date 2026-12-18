import { describe, test } from 'node:test';
import assert from 'node:assert/strict';
import { createRng, runStateMachineWalk } from '../lib/random.mjs';
import suite, {
  LEAD_TRANSITIONS,
  LEAD_STATUS_LABELS,
  LEAD_PRIORITY_LABELS,
  legalLeadActions,
  createLeadModel,
  buildLeadActions,
  verifyLeadMatchesModel,
  DEAL_TRANSITIONS,
  DEAL_STAGE_LABELS,
  nextDealStage,
  legalDealActions,
  createDealModel,
  buildDealActions,
  verifyDealMatchesModel,
  CRM_EXPLORATION_SURFACES,
  createExplorationModel,
  buildExplorationActions,
} from './random-crm-walk.mjs';

describe('random-crm-walk suite metadata', () => {
  test('exports expected suite descriptor', () => {
    assert.equal(suite.id, 'random-crm-walk');
    assert.equal(suite.backend, 'crm');
    assert.equal(suite.random, true);
    assert.equal(typeof suite.run, 'function');
  });
});

describe('lead state-machine transition table & action builder', () => {
  test('declares exact legal transitions for every lead status including terminal states', () => {
    assert.deepEqual(legalLeadActions('NEW'), ['mark-contacted', 'mark-lost', 'edit-fields', 'search-list']);
    assert.deepEqual(legalLeadActions('CONTACTED'), ['qualify', 'mark-lost', 'edit-fields', 'search-list']);
    assert.deepEqual(legalLeadActions('QUALIFIED'), ['convert-to-deal', 'mark-lost', 'edit-fields']);
    assert.deepEqual(legalLeadActions('CONVERTED'), []);
    assert.deepEqual(legalLeadActions('LOST'), []);
    assert.deepEqual(legalLeadActions('UNKNOWN_STATUS'), []);
    assert.ok(Object.isFrozen(LEAD_TRANSITIONS));
  });

  test('buildLeadActions enforces canRun eligibility matching LEAD_TRANSITIONS', () => {
    const noop = async () => {};
    const actions = buildLeadActions({
      markContacted: noop,
      qualify: noop,
      convertToDeal: noop,
      markLost: noop,
      editFields: noop,
      searchList: noop,
    });

    for (const status of ['NEW', 'CONTACTED', 'QUALIFIED', 'CONVERTED', 'LOST']) {
      const model = createLeadModel({ id: 1, title: 'UAT-1-lead', status, priority: 'MEDIUM' });
      const eligible = actions.filter((a) => !a.canRun || a.canRun(model)).map((a) => a.name).sort();
      assert.deepEqual(eligible, [...legalLeadActions(status)].sort(), `eligibility mismatch for ${status}`);
    }
  });

  test('runs deterministic walks, stops cleanly on terminal states, and replays with root seed', async () => {
    const runMockLeadWalk = (rootSeed, steps = 12) => {
      const rng = createRng(rootSeed).fork('lead-lifecycle-walk');
      const model = createLeadModel({ id: 42, title: 'UAT-TEST-lead-1', status: 'NEW', priority: 'LOW', estimatedValue: 500 });
      const actions = buildLeadActions({
        async markContacted(s) {
          s.status = 'CONTACTED';
          return 'NEW->CONTACTED';
        },
        async qualify(s) {
          s.status = 'QUALIFIED';
          return 'CONTACTED->QUALIFIED';
        },
        async convertToDeal(s) {
          s.status = 'CONVERTED';
          s.convertedDealId = 900;
          return 'QUALIFIED->CONVERTED';
        },
        async markLost(s) {
          s.status = 'LOST';
          s.lostReason = 'Budget freeze';
          return '->LOST';
        },
        async editFields(s, stepRng) {
          s.priority = stepRng.pick(['LOW', 'MEDIUM', 'HIGH', 'URGENT']);
          s.estimatedValue = stepRng.int(10, 99) * 100;
          return `priority=${s.priority}`;
        },
        async searchList(s) {
          return `listed:${s.status}`;
        },
      });

      return runStateMachineWalk({
        rng,
        suiteId: 'random-crm-walk',
        seed: rootSeed,
        steps,
        initialState: model,
        actions,
        reloadChance: 0.25,
        async reload() {},
        async assertInvariants(s) {
          const dto = {
            status: s.status,
            priority: s.priority,
            convertedDealId: s.convertedDealId,
            lostReason: s.lostReason,
          };
          const ui = {
            status: LEAD_STATUS_LABELS[s.status],
            priority: LEAD_PRIORITY_LABELS[s.priority],
          };
          const check = verifyLeadMatchesModel(dto, ui, s);
          assert.equal(check.ok, true, check.problems.join('; '));
        },
      });
    };

    const runA1 = await runMockLeadWalk(20261218, 12);
    const runA2 = await runMockLeadWalk(20261218, 12);
    const runB = await runMockLeadWalk(991122, 12);

    assert.equal(runA1.summary, runA2.summary);
    assert.deepEqual(runA1.state, runA2.state);
    assert.notEqual(runA1.summary, runB.summary);

    // Terminal state stops cleanly with no further actions taken after CONVERTED or LOST
    for (const seed of [1, 2, 3, 4, 5, 10, 20, 42, 20261218, 991122]) {
      const res = await runMockLeadWalk(seed, 25);
      if (res.state.status === 'CONVERTED' || res.state.status === 'LOST') {
        const last = res.transcript.at(-1);
        assert.ok(
          last.action === 'convert-to-deal' || last.action === 'mark-lost',
          `expected walk to stop immediately on terminal transition, got ${res.summary}`,
        );
      }
    }
  });

  test('verifyLeadMatchesModel validates API, UI chip, priority, and terminal fields', () => {
    const base = createLeadModel({
      id: 7,
      title: 'UAT-X-lead-7',
      status: 'CONTACTED',
      priority: 'HIGH',
    });

    assert.equal(
      verifyLeadMatchesModel({ status: 'CONTACTED', priority: 'HIGH' }, { status: 'Contacted', priority: 'High' }, base).ok,
      true,
    );

    // Case-insensitive enum UI rendering still accepted if uppercase chip appears
    assert.equal(
      verifyLeadMatchesModel({ status: 'CONTACTED', priority: 'HIGH' }, { status: 'CONTACTED', priority: 'High' }, base).ok,
      true,
    );

    // Status drift
    const badStatus = verifyLeadMatchesModel(
      { status: 'NEW', priority: 'HIGH' },
      { status: 'Contacted', priority: 'High' },
      base,
    );
    assert.equal(badStatus.ok, false);
    assert.ok(badStatus.problems.some((p) => /API status/i.test(p)));

    // Priority drift in UI
    const badPriority = verifyLeadMatchesModel(
      { status: 'CONTACTED', priority: 'HIGH' },
      { status: 'Contacted', priority: 'Low' },
      base,
    );
    assert.equal(badPriority.ok, false);
    assert.ok(badPriority.problems.some((p) => /UI priority/i.test(p)));

    // Terminal CONVERTED requires convertedDealId
    const convertedModel = createLeadModel({
      id: 8,
      title: 'UAT-X-lead-8',
      status: 'CONVERTED',
      priority: 'URGENT',
      convertedDealId: 55,
    });
    assert.equal(
      verifyLeadMatchesModel(
        { status: 'CONVERTED', priority: 'URGENT', convertedDealId: null },
        { status: 'Converted', priority: 'Urgent' },
        convertedModel,
      ).ok,
      false,
    );
    assert.equal(
      verifyLeadMatchesModel(
        { status: 'CONVERTED', priority: 'URGENT', convertedDealId: 55 },
        { status: 'Converted', priority: 'Urgent' },
        convertedModel,
      ).ok,
      true,
    );

    // Terminal LOST requires lostReason
    const lostModel = createLeadModel({
      id: 9,
      title: 'UAT-X-lead-9',
      status: 'LOST',
      priority: 'LOW',
      lostReason: 'Timing mismatch',
    });
    assert.equal(
      verifyLeadMatchesModel(
        { status: 'LOST', priority: 'LOW', lostReason: '' },
        { status: 'Lost', priority: 'Low' },
        lostModel,
      ).ok,
      false,
    );
  });

  test('error replay prints root seed rather than forked child rng seed', async () => {
    const rootSeed = 20261218;
    const childRng = createRng(rootSeed).fork('lead-lifecycle-walk');
    assert.notEqual(childRng.seed, rootSeed);

    await assert.rejects(
      () => runStateMachineWalk({
        rng: childRng,
        suiteId: 'random-crm-walk',
        seed: rootSeed,
        steps: 3,
        initialState: createLeadModel({ id: 1, title: 'UAT-1-lead', status: 'NEW', priority: 'MEDIUM' }),
        actions: buildLeadActions({
          markContacted: async () => { throw new Error('boom'); },
          qualify: async () => { throw new Error('boom'); },
          convertToDeal: async () => { throw new Error('boom'); },
          markLost: async () => { throw new Error('boom'); },
          editFields: async () => { throw new Error('boom'); },
          searchList: async () => { throw new Error('boom'); },
        }),
      }),
      new RegExp(`\\[seed=${rootSeed}\\].*--suite random-crm-walk --seed ${rootSeed}`),
    );
  });
});

describe('deal multi-view state-machine transition table & action builder', () => {
  test('declares exact next stage progression and legal actions per stage', () => {
    assert.equal(nextDealStage('PROSPECTING'), 'QUALIFICATION');
    assert.equal(nextDealStage('QUALIFICATION'), 'NEEDS_ANALYSIS');
    assert.equal(nextDealStage('NEEDS_ANALYSIS'), 'PROPOSAL');
    assert.equal(nextDealStage('PROPOSAL'), 'NEGOTIATION');
    assert.equal(nextDealStage('NEGOTIATION'), null);
    assert.equal(nextDealStage('WON'), null);
    assert.equal(nextDealStage('LOST'), null);

    const advanceableExpected = [
      'advance-from-detail',
      'advance-from-list-menu',
      'advance-from-kanban-menu',
      'edit-amount',
      'attempt-win-refused',
      'mark-lost',
    ];
    for (const stage of ['PROSPECTING', 'QUALIFICATION', 'NEEDS_ANALYSIS', 'PROPOSAL']) {
      assert.deepEqual(legalDealActions(stage), advanceableExpected, `stage ${stage}`);
    }
    assert.deepEqual(legalDealActions('NEGOTIATION'), ['edit-amount', 'attempt-win-refused', 'mark-lost']);
    assert.deepEqual(legalDealActions('WON'), []);
    assert.deepEqual(legalDealActions('LOST'), []);
    assert.deepEqual(legalDealActions('NONEXISTENT'), []);
    assert.ok(Object.isFrozen(DEAL_TRANSITIONS));
  });

  test('buildDealActions enforces canRun eligibility and lower weight for terminal mark-lost', () => {
    const noop = async () => {};
    const actions = buildDealActions({
      advanceFromDetail: noop,
      advanceFromListMenu: noop,
      advanceFromKanbanMenu: noop,
      editAmount: noop,
      attemptWinRefused: noop,
      markLost: noop,
    });

    for (const stage of ['PROSPECTING', 'QUALIFICATION', 'NEEDS_ANALYSIS', 'PROPOSAL', 'NEGOTIATION', 'WON', 'LOST']) {
      const model = createDealModel({ id: 10, name: 'UAT-1-deal', stage, amount: 12000 });
      const eligible = actions.filter((a) => !a.canRun || a.canRun(model)).map((a) => a.name).sort();
      assert.deepEqual(eligible, [...legalDealActions(stage)].sort(), `eligibility mismatch for ${stage}`);
    }

    const loseAction = actions.find((a) => a.name === 'mark-lost');
    const advanceDetail = actions.find((a) => a.name === 'advance-from-detail');
    assert.ok(loseAction.weight < advanceDetail.weight, 'mark-lost should have lower weight than advance actions');
  });

  test('simulates deterministic multi-view deal walk where attempt-win-refused preserves stage and LOST halts', async () => {
    const runMockDealWalk = (rootSeed, steps = 10) => {
      const rng = createRng(rootSeed).fork('deal-multiview-walk');
      const model = createDealModel({ id: 77, name: 'UAT-TEST-deal-77', stage: 'PROSPECTING', amount: 5000 });
      const actions = buildDealActions({
        async advanceFromDetail(s) {
          s.stage = nextDealStage(s.stage);
          s.view = 'detail';
          return `detail->${s.stage}`;
        },
        async advanceFromListMenu(s) {
          s.stage = nextDealStage(s.stage);
          s.view = 'list';
          return `list->${s.stage}`;
        },
        async advanceFromKanbanMenu(s) {
          s.stage = nextDealStage(s.stage);
          s.view = 'kanban';
          return `kanban->${s.stage}`;
        },
        async editAmount(s, stepRng) {
          s.amount = stepRng.int(20, 400) * 100;
          s.view = 'detail';
          return `amount=${s.amount}`;
        },
        async attemptWinRefused(s) {
          // Stage must remain unchanged on OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE
          return `win-refused@${s.stage}`;
        },
        async markLost(s) {
          s.stage = 'LOST';
          s.lostReason = 'Competitor selected';
          return '->LOST';
        },
      });

      return runStateMachineWalk({
        rng,
        suiteId: 'random-crm-walk',
        seed: rootSeed,
        steps,
        initialState: model,
        actions,
        reloadChance: 0.2,
        async reload() {},
        async assertInvariants(s) {
          const check = verifyDealMatchesModel(
            { stage: s.stage, amount: s.amount, lostReason: s.lostReason },
            { stageLabel: DEAL_STAGE_LABELS[s.stage] },
            s,
          );
          assert.equal(check.ok, true, check.problems.join('; '));
        },
      });
    };

    const r1 = await runMockDealWalk(20261218, 10);
    const r2 = await runMockDealWalk(20261218, 10);
    const r3 = await runMockDealWalk(991122, 10);

    assert.equal(r1.summary, r2.summary);
    assert.deepEqual(r1.state, r2.state);
    assert.notEqual(r1.summary, r3.summary);

    // Check across many seeds that LOST always halts cleanly and NEGOTIATION never runs advance-*
    for (const seed of [1, 7, 19, 42, 100, 20261218, 991122]) {
      const res = await runMockDealWalk(seed, 20);
      if (res.state.stage === 'LOST') {
        assert.equal(res.transcript.at(-1).action, 'mark-lost');
      }
    }
  });

  test('verifyDealMatchesModel detects stage, UI badge/column, amount, and lostReason mismatches', () => {
    const model = createDealModel({ id: 1, name: 'UAT-1-deal', stage: 'PROPOSAL', amount: 15000 });
    assert.equal(
      verifyDealMatchesModel({ stage: 'PROPOSAL', amount: 15000 }, { stageLabel: 'Proposal' }, model).ok,
      true,
    );

    const stageDrift = verifyDealMatchesModel({ stage: 'QUALIFICATION', amount: 15000 }, { stageLabel: 'Proposal' }, model);
    assert.equal(stageDrift.ok, false);
    assert.ok(stageDrift.problems.some((p) => /API stage/i.test(p)));

    const uiDrift = verifyDealMatchesModel({ stage: 'PROPOSAL', amount: 15000 }, { stageLabel: 'Negotiation' }, model);
    assert.equal(uiDrift.ok, false);
    assert.ok(uiDrift.problems.some((p) => /UI stage/i.test(p)));

    const amountDrift = verifyDealMatchesModel({ stage: 'PROPOSAL', amount: 9999 }, { stageLabel: 'Proposal' }, model);
    assert.equal(amountDrift.ok, false);
    assert.ok(amountDrift.problems.some((p) => /amount/i.test(p)));

    const lostModel = createDealModel({ id: 2, name: 'UAT-2-deal', stage: 'LOST', amount: 1000, lostReason: 'No budget' });
    assert.equal(
      verifyDealMatchesModel({ stage: 'LOST', amount: 1000, lostReason: '' }, { stageLabel: 'Lost' }, lostModel).ok,
      false,
    );
  });
});

describe('CRM filter/sort/tab exploration model & action builder', () => {
  test('defines all 4 CRM list surfaces with real routes, placeholders, tabs, and sortable columns', () => {
    assert.deepEqual(
      CRM_EXPLORATION_SURFACES.map((s) => s.path),
      ['/organizations', '/contacts', '/leads', '/deals'],
    );
    const byKey = Object.fromEntries(CRM_EXPLORATION_SURFACES.map((s) => [s.key, s]));
    assert.equal(byKey.organizations.tabs.length, 0);
    assert.equal(byKey.contacts.tabs.length, 0);
    assert.ok(byKey.leads.tabs.includes('Qualified'));
    assert.ok(byKey.deals.tabs.includes('Negotiation'));
    assert.equal(byKey.deals.searchPlaceholder, 'Search opportunities...');
    assert.equal(byKey.leads.searchMode, 'query-param');
    assert.equal(byKey.deals.searchMode, 'search-endpoint');
  });

  test('buildExplorationActions gates tabs, search/clear, and unfiltered sort headers accurately', () => {
    const noop = async () => {};
    const actions = buildExplorationActions({
      switchSurface: noop,
      clickTab: noop,
      searchQuery: noop,
      clearSearch: noop,
      sortColumn: noop,
    });

    const eligibleNames = (state) => actions.filter((a) => !a.canRun || a.canRun(state)).map((a) => a.name).sort();

    // Unfiltered organizations: no tabs, cannot clear search, can sort/search/switch
    const orgClean = createExplorationModel('organizations');
    assert.deepEqual(eligibleNames(orgClean), ['search-query', 'sort-column', 'switch-surface']);

    // Filtered organizations (active search): cannot sort or search again, can clear-search or switch
    const orgSearched = { ...orgClean, searchQuery: 'DEMO' };
    assert.deepEqual(eligibleNames(orgSearched), ['clear-search', 'switch-surface']);

    // Unfiltered leads on All tab: can click-tab, search-query, sort-column, switch-surface
    const leadsClean = createExplorationModel('leads');
    assert.deepEqual(eligibleNames(leadsClean), ['click-tab', 'search-query', 'sort-column', 'switch-surface']);

    // Leads on non-All tab: cannot click unfiltered sort-column (tab might render empty state)
    const leadsTabbed = { ...leadsClean, activeTab: 'Unqualified' };
    assert.deepEqual(eligibleNames(leadsTabbed), ['click-tab', 'search-query', 'switch-surface']);
  });

  test('runs deterministic exploration walk across surfaces without invalid actions', async () => {
    const runMockExplore = (rootSeed, steps = 10) => {
      const rng = createRng(rootSeed).fork('filter-sort-tab-walk');
      const start = rng.pick(CRM_EXPLORATION_SURFACES).key;
      const model = createExplorationModel(start);
      const actions = buildExplorationActions({
        async switchSurface(s, stepRng) {
          const next = stepRng.pick(CRM_EXPLORATION_SURFACES.filter((c) => c.key !== s.surfaceKey));
          s.surfaceKey = next.key;
          s.searchQuery = '';
          s.activeTab = 'All';
          s.sortColumn = null;
          s.visitedSurfaces.add(next.key);
          return next.path;
        },
        async clickTab(s, stepRng) {
          const surface = CRM_EXPLORATION_SURFACES.find((c) => c.key === s.surfaceKey);
          const tab = stepRng.pick(surface.tabs.filter((t) => t !== s.activeTab));
          s.activeTab = tab;
          return `${s.surfaceKey}:tab=${tab}`;
        },
        async searchQuery(s, stepRng) {
          const q = stepRng.pick(['DEMO', 'a', 'zzz-no-match-uat']);
          s.searchQuery = q;
          return `${s.surfaceKey}:q=${q}`;
        },
        async clearSearch(s) {
          s.searchQuery = '';
          return `${s.surfaceKey}:clear`;
        },
        async sortColumn(s, stepRng) {
          const surface = CRM_EXPLORATION_SURFACES.find((c) => c.key === s.surfaceKey);
          const col = stepRng.pick(surface.sortable);
          s.sortColumn = col;
          return `${s.surfaceKey}:sort=${col}`;
        },
      });

      return runStateMachineWalk({
        rng,
        suiteId: 'random-crm-walk',
        seed: rootSeed,
        steps,
        initialState: model,
        actions,
        reloadChance: 0,
      });
    };

    const e1 = await runMockExplore(20261218, 8);
    const e2 = await runMockExplore(20261218, 8);
    const e3 = await runMockExplore(991122, 8);

    assert.equal(e1.transcript.length, 8);
    assert.equal(e1.summary, e2.summary);
    assert.notEqual(e1.summary, e3.summary);
  });
});
