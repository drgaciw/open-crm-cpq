/**
 * Randomized model-based CRM UAT suite (`random-crm-walk`).
 *
 * Exercises deterministic, replayable state-machine walks across:
 *   1. Lead lifecycle + edit + list-search parity (`random-crm.lead-lifecycle-walk`)
 *   2. Deal multi-view progression across Detail, List row menu, and Kanban card menu,
 *      including amount edits, refused Won without an accepted quote, and Lost (`random-crm.deal-multiview-walk`)
 *   3. Randomized CRM list exploration across Accounts, Contacts, Leads, and Opportunities
 *      (tabs, searches, clear-search, unfiltered sort headers) (`random-crm.filter-sort-tab-walk`)
 *
 * Every entity created (including deals produced by Convert to Deal) is tracked in `api.track(...)`
 * so teardown leaves zero residue and never touches seeded `DEMO-*` records.
 */
import { goto } from '../../lib/browser.mjs';
import { runCheck, waitUntil } from '../../lib/health.mjs';
import { withNativeDialog } from '../../lib/dialogs.mjs';
import { dismissSnackbars } from '../../lib/overlays.mjs';
import { scopeLocator, controlLocator, fillField, readField } from '../../lib/fields.mjs';
import { ensure } from '../fixtures.mjs';
import { list as leadListSpec, detail as leadDetailSpec, STATUS_TABS as LEAD_TABS } from '../specs/leads.mjs';
import { list as dealListSpec, detail as dealDetailSpec, STAGES as DEAL_STAGES, stageLabel } from '../specs/deals.mjs';
import { list as orgListSpec } from '../specs/organizations.mjs';
import { list as contactListSpec } from '../specs/contacts.mjs';
import { openLead, expectApiStatus } from '../workflows/lead-lifecycle.mjs';
import { openDeal, expectApiStage, expectWinRefused } from '../workflows/deal-lifecycle.mjs';
import { named, squash, searchBox, findRow, openRowMenu } from '../lib/suite-helpers.mjs';
import {
  randomOrgPayload,
  randomContactPayload,
  randomLeadPayload,
  randomDealPayload,
  formatTranscript,
  runStateMachineWalk,
} from '../lib/random.mjs';

const SUITE_ID = 'random-crm-walk';
const LEADS_API = '/api/v1/leads';
const DEALS_API = '/api/v1/deals';
const KANBAN_TRIGGER = 'Deal stage actions';

export const LEAD_PRIORITIES = Object.freeze(['LOW', 'MEDIUM', 'HIGH', 'URGENT']);
export const LEAD_SOURCES = Object.freeze(['Website', 'Referral', 'Conference', 'Partner', 'Outbound', 'Webinar']);

export const LEAD_STATUS_LABELS = Object.freeze({
  NEW: 'New',
  CONTACTED: 'Contacted',
  QUALIFIED: 'Qualified',
  UNQUALIFIED: 'Unqualified',
  CONVERTED: 'Converted',
  LOST: 'Lost',
});

export const LEAD_PRIORITY_LABELS = Object.freeze({
  LOW: 'Low',
  MEDIUM: 'Medium',
  HIGH: 'High',
  URGENT: 'Urgent',
});

export const LEAD_TRANSITIONS = Object.freeze({
  NEW: Object.freeze(['mark-contacted', 'mark-lost', 'edit-fields', 'search-list']),
  CONTACTED: Object.freeze(['qualify', 'mark-lost', 'edit-fields', 'search-list']),
  QUALIFIED: Object.freeze(['convert-to-deal', 'mark-lost', 'edit-fields']),
  CONVERTED: Object.freeze([]),
  LOST: Object.freeze([]),
});

export const DEAL_STAGE_LABELS = Object.freeze(
  Object.fromEntries(DEAL_STAGES.map((s) => [s.value, s.label])),
);

const DEAL_NEXT_STAGE = Object.freeze({
  PROSPECTING: 'QUALIFICATION',
  QUALIFICATION: 'NEEDS_ANALYSIS',
  NEEDS_ANALYSIS: 'PROPOSAL',
  PROPOSAL: 'NEGOTIATION',
});

const DEAL_ADVANCEABLE_ACTIONS = Object.freeze([
  'advance-from-detail',
  'advance-from-list-menu',
  'advance-from-kanban-menu',
  'edit-amount',
  'attempt-win-refused',
  'mark-lost',
]);

export const DEAL_TRANSITIONS = Object.freeze({
  PROSPECTING: DEAL_ADVANCEABLE_ACTIONS,
  QUALIFICATION: DEAL_ADVANCEABLE_ACTIONS,
  NEEDS_ANALYSIS: DEAL_ADVANCEABLE_ACTIONS,
  PROPOSAL: DEAL_ADVANCEABLE_ACTIONS,
  NEGOTIATION: Object.freeze(['edit-amount', 'attempt-win-refused', 'mark-lost']),
  WON: Object.freeze([]),
  LOST: Object.freeze([]),
});

export const CRM_EXPLORATION_SURFACES = Object.freeze([
  Object.freeze({
    key: 'organizations',
    path: orgListSpec.path,
    apiPath: '/api/v1/organizations',
    searchMode: 'search-endpoint',
    searchPlaceholder: orgListSpec.searchPlaceholder,
    tabs: Object.freeze([]),
    sortable: Object.freeze([...orgListSpec.tables[0].sortable]),
  }),
  Object.freeze({
    key: 'contacts',
    path: contactListSpec.path,
    apiPath: '/api/v1/contacts',
    searchMode: 'search-endpoint',
    searchPlaceholder: contactListSpec.searchPlaceholder,
    tabs: Object.freeze([]),
    sortable: Object.freeze([...contactListSpec.tables[0].sortable]),
  }),
  Object.freeze({
    key: 'leads',
    path: leadListSpec.path,
    apiPath: LEADS_API,
    searchMode: 'query-param',
    searchPlaceholder: leadListSpec.searchPlaceholder,
    tabs: Object.freeze(LEAD_TABS.map((t) => t.label)),
    sortable: Object.freeze([...leadListSpec.tables[0].sortable]),
  }),
  Object.freeze({
    key: 'deals',
    path: dealListSpec.path,
    apiPath: DEALS_API,
    searchMode: 'search-endpoint',
    searchPlaceholder: dealListSpec.searchPlaceholder,
    tabs: Object.freeze(['All', ...DEAL_STAGES.map((s) => s.label)]),
    sortable: Object.freeze([...dealListSpec.tables[0].sortable]),
  }),
]);

const LEAD_LOST_REASONS = Object.freeze([
  'Budget reprioritized (UAT)',
  'No active timeline (UAT)',
  'Selected incumbent vendor (UAT)',
]);

const DEAL_LOST_REASONS = Object.freeze([
  'Went with competitor (UAT)',
  'Project deferred to next fiscal year (UAT)',
  'Pricing outside budget (UAT)',
]);

const EXPLORATION_SEARCH_QUERIES = Object.freeze([
  'DEMO',
  'a',
  'e',
  'Tech',
  'zzz-no-match-uat',
]);

// ── Pure state-machine & reference-model helpers (unit-tested without Playwright) ──

/** @param {string} status @returns {readonly string[]} */
export function legalLeadActions(status) {
  return LEAD_TRANSITIONS[status] ?? [];
}

/** @param {object} lead */
export function createLeadModel(lead) {
  return {
    id: lead.id,
    title: lead.title,
    status: lead.status ?? 'NEW',
    priority: lead.priority ?? 'MEDIUM',
    source: lead.source ?? null,
    estimatedValue: lead.estimatedValue != null ? Number(lead.estimatedValue) : null,
    convertedDealId: lead.convertedDealId ?? null,
    lostReason: lead.lostReason ?? null,
  };
}

/**
 * Build weighted `runStateMachineWalk` actions for the lead lifecycle.
 *
 * @param {{
 *   markContacted: (s: object, rng: object) => Promise<string|void>|string|void,
 *   qualify: (s: object, rng: object) => Promise<string|void>|string|void,
 *   convertToDeal: (s: object, rng: object) => Promise<string|void>|string|void,
 *   markLost: (s: object, rng: object) => Promise<string|void>|string|void,
 *   editFields: (s: object, rng: object) => Promise<string|void>|string|void,
 *   searchList: (s: object, rng: object) => Promise<string|void>|string|void,
 * }} handlers
 */
export function buildLeadActions(handlers) {
  return [
    {
      name: 'mark-contacted',
      weight: 4,
      canRun: (s) => legalLeadActions(s.status).includes('mark-contacted'),
      run: (s, rng) => handlers.markContacted(s, rng),
    },
    {
      name: 'qualify',
      weight: 4,
      canRun: (s) => legalLeadActions(s.status).includes('qualify'),
      run: (s, rng) => handlers.qualify(s, rng),
    },
    {
      name: 'convert-to-deal',
      weight: 4,
      canRun: (s) => legalLeadActions(s.status).includes('convert-to-deal'),
      run: (s, rng) => handlers.convertToDeal(s, rng),
    },
    {
      name: 'edit-fields',
      weight: 3,
      canRun: (s) => legalLeadActions(s.status).includes('edit-fields'),
      run: (s, rng) => handlers.editFields(s, rng),
    },
    {
      name: 'search-list',
      weight: 2,
      canRun: (s) => legalLeadActions(s.status).includes('search-list'),
      run: (s, rng) => handlers.searchList(s, rng),
    },
    {
      name: 'mark-lost',
      weight: 1,
      canRun: (s) => legalLeadActions(s.status).includes('mark-lost'),
      run: (s, rng) => handlers.markLost(s, rng),
    },
  ];
}

/**
 * Compare Lead API DTO and observed UI values against the reference model.
 *
 * @param {{ status?: string, priority?: string, convertedDealId?: number|string|null, lostReason?: string|null }} dto
 * @param {{ status?: string, priority?: string }} ui
 * @param {ReturnType<typeof createLeadModel>} model
 * @returns {{ ok: boolean, problems: string[] }}
 */
export function verifyLeadMatchesModel(dto, ui, model) {
  const problems = [];
  const expectedStatusLabel = LEAD_STATUS_LABELS[model.status] ?? model.status;
  const expectedPriorityLabel = LEAD_PRIORITY_LABELS[model.priority] ?? model.priority;

  if (dto?.status !== model.status) {
    problems.push(`API status is "${dto?.status}", expected "${model.status}"`);
  }
  if (dto?.priority !== model.priority) {
    problems.push(`API priority is "${dto?.priority}", expected "${model.priority}"`);
  }

  const uiStatus = squash(ui?.status);
  if (uiStatus.toUpperCase() !== model.status && uiStatus !== expectedStatusLabel) {
    problems.push(`UI status chip is "${uiStatus}", expected "${expectedStatusLabel}"`);
  }

  const uiPriority = squash(ui?.priority);
  if (uiPriority.toUpperCase() !== model.priority && uiPriority !== expectedPriorityLabel) {
    problems.push(`UI priority is "${uiPriority}", expected "${expectedPriorityLabel}"`);
  }

  if (model.status === 'CONVERTED') {
    if (dto?.convertedDealId == null) {
      problems.push('CONVERTED lead is missing convertedDealId in API response');
    } else if (model.convertedDealId != null && String(dto.convertedDealId) !== String(model.convertedDealId)) {
      problems.push(`API convertedDealId is ${dto.convertedDealId}, expected ${model.convertedDealId}`);
    }
  }

  if (model.status === 'LOST') {
    const actualReason = squash(dto?.lostReason);
    if (!actualReason) {
      problems.push('LOST lead has empty lostReason in API response');
    } else if (model.lostReason && actualReason !== squash(model.lostReason)) {
      problems.push(`API lostReason is "${actualReason}", expected "${model.lostReason}"`);
    }
  }

  return { ok: problems.length === 0, problems };
}

/** @param {string} stage @returns {string|null} */
export function nextDealStage(stage) {
  return DEAL_NEXT_STAGE[stage] ?? null;
}

/** @param {string} stage @returns {readonly string[]} */
export function legalDealActions(stage) {
  return DEAL_TRANSITIONS[stage] ?? [];
}

/** @param {object} deal */
export function createDealModel(deal) {
  return {
    id: deal.id,
    name: deal.name,
    stage: deal.stage ?? 'PROSPECTING',
    amount: deal.amount != null ? Number(deal.amount) : null,
    lostReason: deal.lostReason ?? null,
    view: 'detail',
  };
}

/**
 * Build weighted `runStateMachineWalk` actions for the multi-view deal walk.
 *
 * @param {{
 *   advanceFromDetail: (s: object, rng: object) => Promise<string|void>|string|void,
 *   advanceFromListMenu: (s: object, rng: object) => Promise<string|void>|string|void,
 *   advanceFromKanbanMenu: (s: object, rng: object) => Promise<string|void>|string|void,
 *   editAmount: (s: object, rng: object) => Promise<string|void>|string|void,
 *   attemptWinRefused: (s: object, rng: object) => Promise<string|void>|string|void,
 *   markLost: (s: object, rng: object) => Promise<string|void>|string|void,
 * }} handlers
 */
export function buildDealActions(handlers) {
  return [
    {
      name: 'advance-from-detail',
      weight: 3,
      canRun: (s) => legalDealActions(s.stage).includes('advance-from-detail'),
      run: (s, rng) => handlers.advanceFromDetail(s, rng),
    },
    {
      name: 'advance-from-list-menu',
      weight: 3,
      canRun: (s) => legalDealActions(s.stage).includes('advance-from-list-menu'),
      run: (s, rng) => handlers.advanceFromListMenu(s, rng),
    },
    {
      name: 'advance-from-kanban-menu',
      weight: 3,
      canRun: (s) => legalDealActions(s.stage).includes('advance-from-kanban-menu'),
      run: (s, rng) => handlers.advanceFromKanbanMenu(s, rng),
    },
    {
      name: 'edit-amount',
      weight: 3,
      canRun: (s) => legalDealActions(s.stage).includes('edit-amount'),
      run: (s, rng) => handlers.editAmount(s, rng),
    },
    {
      name: 'attempt-win-refused',
      weight: 2,
      canRun: (s) => legalDealActions(s.stage).includes('attempt-win-refused'),
      run: (s, rng) => handlers.attemptWinRefused(s, rng),
    },
    {
      name: 'mark-lost',
      weight: 1,
      canRun: (s) => legalDealActions(s.stage).includes('mark-lost'),
      run: (s, rng) => handlers.markLost(s, rng),
    },
  ];
}

/**
 * Compare Deal API DTO and observed UI stage badge/column against the reference model.
 *
 * @param {{ stage?: string, amount?: number|string|null, lostReason?: string|null }} dto
 * @param {{ stageLabel?: string }} ui
 * @param {ReturnType<typeof createDealModel>} model
 * @returns {{ ok: boolean, problems: string[] }}
 */
export function verifyDealMatchesModel(dto, ui, model) {
  const problems = [];
  const expectedStageLabel = DEAL_STAGE_LABELS[model.stage] ?? model.stage;

  if (dto?.stage !== model.stage) {
    problems.push(`API stage is "${dto?.stage}", expected "${model.stage}"`);
  }

  const uiStage = squash(ui?.stageLabel);
  if (uiStage !== expectedStageLabel) {
    problems.push(`UI stage is "${uiStage}" (view=${model.view}), expected "${expectedStageLabel}"`);
  }

  if (model.amount != null && Number(dto?.amount) !== Number(model.amount)) {
    problems.push(`API amount is ${dto?.amount}, expected ${model.amount}`);
  }

  if (model.stage === 'LOST') {
    const actualReason = squash(dto?.lostReason);
    if (!actualReason) {
      problems.push('LOST deal has empty lostReason in API response');
    } else if (model.lostReason && actualReason !== squash(model.lostReason)) {
      problems.push(`API lostReason is "${actualReason}", expected "${model.lostReason}"`);
    }
  }

  return { ok: problems.length === 0, problems };
}

/** @param {string} [surfaceKey='organizations'] */
export function createExplorationModel(surfaceKey = 'organizations') {
  return {
    surfaceKey,
    searchQuery: '',
    activeTab: 'All',
    sortColumn: null,
    visitedSurfaces: new Set([surfaceKey]),
  };
}

function surfaceByKey(key) {
  return CRM_EXPLORATION_SURFACES.find((s) => s.key === key);
}

/**
 * Build weighted `runStateMachineWalk` actions for randomized CRM list exploration.
 *
 * @param {{
 *   switchSurface: (s: object, rng: object) => Promise<string|void>|string|void,
 *   clickTab: (s: object, rng: object) => Promise<string|void>|string|void,
 *   searchQuery: (s: object, rng: object) => Promise<string|void>|string|void,
 *   clearSearch: (s: object, rng: object) => Promise<string|void>|string|void,
 *   sortColumn: (s: object, rng: object) => Promise<string|void>|string|void,
 * }} handlers
 */
export function buildExplorationActions(handlers) {
  return [
    {
      name: 'switch-surface',
      weight: 3,
      canRun: () => true,
      run: (s, rng) => handlers.switchSurface(s, rng),
    },
    {
      name: 'click-tab',
      weight: 3,
      canRun: (s) => (surfaceByKey(s.surfaceKey)?.tabs.length ?? 0) > 0,
      run: (s, rng) => handlers.clickTab(s, rng),
    },
    {
      name: 'search-query',
      weight: 3,
      canRun: (s) => !s.searchQuery,
      run: (s, rng) => handlers.searchQuery(s, rng),
    },
    {
      name: 'clear-search',
      weight: 4,
      canRun: (s) => Boolean(s.searchQuery),
      run: (s, rng) => handlers.clearSearch(s, rng),
    },
    {
      name: 'sort-column',
      weight: 3,
      canRun: (s) => !s.searchQuery && s.activeTab === 'All' && (surfaceByKey(s.surfaceKey)?.sortable.length ?? 0) > 0,
      run: (s, rng) => handlers.sortColumn(s, rng),
    },
  ];
}

// ── Live Playwright helpers ───────────────────────────────────────────────────

const exactButton = (page, name) => page.getByRole('button', { name, exact: true }).first();
const exactRegex = (text) => new RegExp(`^\\s*${String(text).replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\s*$`);

async function dismissErrorBanners(page) {
  const banners = page.locator('.error-banner[role="alert"]');
  const count = await banners.count().catch(() => 0);
  for (let i = 0; i < count; i++) {
    const dismiss = banners.nth(i).getByRole('button', { name: 'Dismiss', exact: true });
    if (await dismiss.isVisible().catch(() => false)) {
      await dismiss.click().catch(() => {});
    }
  }
  await dismissSnackbars(page).catch(() => {});
}

async function findLeadRow(page, title) {
  const responded = page.waitForResponse((response) => {
    if (response.request().method() !== 'GET' || !response.ok()) return false;
    try {
      const url = new URL(response.url());
      return url.pathname === LEADS_API && url.searchParams.get('q') === title;
    } catch {
      return false;
    }
  }, { timeout: 10000 });
  const [row] = await Promise.all([
    findRow(page, {
      path: leadListSpec.path,
      searchPlaceholder: leadListSpec.searchPlaceholder,
      query: title,
      exactBoundary: true,
    }),
    responded,
  ]);
  await row.waitFor({ state: 'visible', timeout: 10000 });
  return row;
}

async function readLeadDetailUi(page, model) {
  const expectedStatus = LEAD_STATUS_LABELS[model.status] ?? model.status;
  const expectedPriority = LEAD_PRIORITY_LABELS[model.priority] ?? model.priority;
  const statusLoc = page.locator('.detail-header app-status-badge').first();
  const priorityLoc = page
    .locator('.detail-header .highlight')
    .filter({ has: page.locator('.highlight-label', { hasText: /^Priority$/ }) })
    .locator('.highlight-value')
    .first();

  return waitUntil(
    async () => ({
      status: squash(await statusLoc.innerText().catch(() => '')),
      priority: squash(await priorityLoc.innerText().catch(() => '')),
    }),
    (ui) =>
      (ui.status === expectedStatus || ui.status.toUpperCase() === model.status)
      && (ui.priority === expectedPriority || ui.priority.toUpperCase() === model.priority),
    {
      timeoutMs: 8000,
      describe: (ui) =>
        `lead detail UI shows status="${ui.status}", priority="${ui.priority}" (expected "${expectedStatus}", "${expectedPriority}")`,
    },
  );
}

const findDealRow = (page, name) => findRow(page, {
  path: dealListSpec.path,
  apiPath: DEALS_API,
  searchPlaceholder: dealListSpec.searchPlaceholder,
  query: name,
  exactBoundary: true,
});

async function openKanbanBoard(page) {
  await goto(page, '/deals/kanban');
  await page.locator('.kanban-column').first().waitFor({ state: 'visible', timeout: 10000 });
}

const kanbanColumn = (page, stage) =>
  page.locator('.kanban-column').filter({
    has: page.locator('.column-title', { hasText: exactRegex(stageLabel(stage)) }),
  });

const kanbanCard = (page, deal) =>
  page.locator('mat-card.deal-card').filter({ hasText: named(deal.name) }).first();

async function expectKanbanCardIn(page, deal, stage) {
  await kanbanColumn(page, stage)
    .locator('mat-card.deal-card')
    .filter({ hasText: named(deal.name) })
    .first()
    .waitFor({ state: 'visible', timeout: 10000 });
}

async function openKanbanCardMenu(page, deal) {
  await kanbanCard(page, deal).getByRole('button', { name: KANBAN_TRIGGER, exact: true }).click();
  await page.getByRole('menuitem').first().waitFor({ state: 'visible', timeout: 8000 });
}

async function readDealListStage(page, deal, expectedLabel) {
  const row = page.getByRole('row').filter({ hasText: named(deal.name) }).first();
  await row.waitFor({ state: 'visible', timeout: 10000 });
  const headers = (await page.locator('tr.mat-mdc-header-row th').allInnerTexts()).map((t) => squash(t));
  const stageCol = headers.findIndex((h) => h.startsWith('Stage'));
  if (stageCol < 0) {
    throw new Error(`Stage column not found in deals table headers [${headers.join(' | ')}]`);
  }
  return waitUntil(
    async () => squash(await row.getByRole('cell').nth(stageCol).innerText().catch(() => '')),
    (text) => text === expectedLabel,
    {
      timeoutMs: 8000,
      describe: (text) => `deal list Stage cell shows "${text}", expected "${expectedLabel}"`,
    },
  );
}

async function readDealDetailStage(page, expectedLabel) {
  const badge = page.locator('.detail-header .stage-badge').first();
  return waitUntil(
    async () => squash(await badge.innerText().catch(() => '')),
    (text) => text === expectedLabel,
    {
      timeoutMs: 8000,
      describe: (text) => `deal detail stage badge shows "${text}", expected "${expectedLabel}"`,
    },
  );
}

async function waitForListRendered(page) {
  await waitUntil(
    async () => {
      const errorBanner = page.locator('.error-banner[role="alert"]').first();
      if (await errorBanner.isVisible().catch(() => false)) {
        const text = squash(await errorBanner.innerText().catch(() => ''));
        throw new Error(`visible error banner on ${new URL(page.url()).pathname}: "${text}"`);
      }
      const hasTable = await page.getByTestId('data-table').isVisible().catch(() => false);
      const hasEmpty = await page.locator('app-empty-state').isVisible().catch(() => false);
      return hasTable || hasEmpty;
    },
    Boolean,
    {
      timeoutMs: 10000,
      describe: () => `neither data-table nor app-empty-state became visible on ${page.url()}`,
    },
  );
}

// ── Suite entry point ─────────────────────────────────────────────────────────

export default {
  id: SUITE_ID,
  backend: 'crm',
  random: true,

  async run(ctx) {
    const { page, api, runId, seed } = ctx;
    const leadFormSpec = leadListSpec.forms[0];
    const leadField = (label) => leadFormSpec.fields.find((f) => f.label === label);
    const leadLoseForm = leadDetailSpec.forms[0];
    const dealFormSpec = dealListSpec.forms[0];
    const dealField = (label) => dealFormSpec.fields.find((f) => f.label === label);
    const dealLoseForm = dealDetailSpec.forms[0];

    // ── Check 1: Lead lifecycle walk ──────────────────────────────────────────
    await runCheck(ctx, 'random-crm.lead-lifecycle-walk', async () => {
      const checkRng = ctx.rng.fork('lead-lifecycle-walk');
      const stepsPerLead = ctx.walkSteps ?? 6;

      const org = await ensure(ctx, 'organization', randomOrgPayload(checkRng, runId));
      const contact = await ensure(ctx, 'contact', {
        ...randomContactPayload(checkRng, runId),
        organizationId: org.id,
      });
      const leads = [
        await ensure(ctx, 'lead', {
          ...randomLeadPayload(checkRng, runId),
          organizationId: org.id,
          contactId: contact.id,
        }),
        await ensure(ctx, 'lead', {
          ...randomLeadPayload(checkRng, runId),
          organizationId: org.id,
          contactId: contact.id,
        }),
      ];

      const summaries = [];

      for (let i = 0; i < leads.length; i++) {
        const lead = leads[i];
        const leadRng = checkRng.fork(`lead-${i}`);
        const initialState = createLeadModel(lead);
        await openLead(page, lead, 'NEW');

        const actions = buildLeadActions({
          async markContacted(s) {
            await exactButton(page, 'Mark Contacted').click();
            await expectApiStatus(api, s.id, 'CONTACTED');
            s.status = 'CONTACTED';
            return 'NEW->CONTACTED';
          },

          async qualify(s) {
            await exactButton(page, 'Qualify').click();
            await expectApiStatus(api, s.id, 'QUALIFIED');
            s.status = 'QUALIFIED';
            return 'CONTACTED->QUALIFIED';
          },

          async convertToDeal(s) {
            await withNativeDialog(
              page,
              { type: 'confirm', message: `Convert "${s.title}" to a deal?` },
              () => exactButton(page, 'Convert to Deal').click(),
            );
            await page.waitForURL(/\/deals\/(\d+)$/, { timeout: 15000 });
            const dealId = page.url().match(/\/deals\/(\d+)$/)[1];
            api.track('deal', dealId, `${DEALS_API}/${dealId}`);
            const dto = await expectApiStatus(api, s.id, 'CONVERTED');
            s.status = 'CONVERTED';
            s.convertedDealId = dto.convertedDealId ?? Number(dealId);
            await openLead(page, s);
            return `deal=${dealId}`;
          },

          async markLost(s, stepRng) {
            const reason = stepRng.pick(LEAD_LOST_REASONS);
            await exactButton(page, 'Mark Lost').click();
            const dialog = scopeLocator(page, leadLoseForm.scope);
            await dialog.waitFor({ state: 'visible', timeout: 8000 });
            await controlLocator(dialog, leadLoseForm.fields[0]).fill(reason);
            await dialog.getByRole('button', { name: leadLoseForm.submit.name, exact: true }).click();
            await dialog.waitFor({ state: 'hidden', timeout: 8000 });
            await expectApiStatus(api, s.id, 'LOST');
            s.status = 'LOST';
            s.lostReason = reason;
            return '->LOST';
          },

          async editFields(s, stepRng) {
            await exactButton(page, 'Edit').click();
            await page.waitForURL((u) => u.pathname === `/leads/${s.id}/edit`, { timeout: 10000 });
            const formScope = scopeLocator(page, leadFormSpec.scope);
            await waitUntil(
              () => readField(formScope, leadField('Title')),
              (v) => v === s.title,
              { timeoutMs: 8000, describe: (v) => `edit form Title holds "${v}", expected "${s.title}"` },
            );

            const otherPriorities = LEAD_PRIORITIES.filter((p) => p !== s.priority);
            const nextPriority = stepRng.pick(otherPriorities);
            const nextSource = stepRng.pick(LEAD_SOURCES);
            const nextValue = stepRng.int(5, 250) * 100;

            await fillField(page, formScope, leadField('Priority'), LEAD_PRIORITY_LABELS[nextPriority]);
            await fillField(page, formScope, leadField('Source'), nextSource);
            await fillField(page, formScope, leadField('Estimated Value'), nextValue);
            await formScope.getByRole('button', { name: 'Update', exact: true }).click();
            await page.waitForURL((u) => u.pathname === `/leads/${s.id}`, { timeout: 15000 });
            await waitUntil(
              () => api.get(`${LEADS_API}/${s.id}`),
              (dto) => dto?.priority === nextPriority && Number(dto?.estimatedValue) === nextValue,
              {
                timeoutMs: 8000,
                describe: (dto) =>
                  `edited lead did not persist priority=${nextPriority} value=${nextValue} (got ${dto?.priority}, ${dto?.estimatedValue})`,
              },
            );
            s.priority = nextPriority;
            s.source = nextSource;
            s.estimatedValue = nextValue;
            return `priority=${nextPriority}`;
          },

          async searchList(s) {
            const row = await findLeadRow(page, s.title);
            const cells = (await row.getByRole('cell').allInnerTexts()).map((t) => squash(t));
            const expectedStatus = LEAD_STATUS_LABELS[s.status];
            const expectedPriority = LEAD_PRIORITY_LABELS[s.priority];
            if (cells[1] !== expectedStatus) {
              throw new Error(`list row status is "${cells[1]}", expected "${expectedStatus}"`);
            }
            if (cells[2] !== expectedPriority) {
              throw new Error(`list row priority is "${cells[2]}", expected "${expectedPriority}"`);
            }
            await row.getByRole('cell').first().click();
            await page.waitForURL((u) => u.pathname === `/leads/${s.id}`, { timeout: 10000 });
            await page.getByRole('heading', { level: 1 }).filter({ hasText: s.title }).waitFor({ state: 'visible' });
            return `list=${expectedStatus}/${expectedPriority}`;
          },
        });

        const result = await runStateMachineWalk({
          rng: leadRng,
          suiteId: SUITE_ID,
          seed,
          steps: stepsPerLead,
          initialState,
          actions,
          reloadChance: 0.25,
          async reload(s) {
            await page.reload({ waitUntil: 'domcontentloaded' });
            await page.waitForLoadState('networkidle').catch(() => {});
            await page.getByRole('heading', { level: 1 }).filter({ hasText: s.title }).waitFor({ state: 'visible', timeout: 10000 });
          },
          async assertInvariants(s) {
            const ui = await readLeadDetailUi(page, s);
            const dto = await api.get(`${LEADS_API}/${s.id}`);
            const verdict = verifyLeadMatchesModel(dto, ui, s);
            if (!verdict.ok) {
              throw new Error(verdict.problems.join('; '));
            }
          },
        });

        summaries.push(`lead${i + 1}[${result.state.status}]: ${formatTranscript(result.transcript)}`);
      }

      return `seed=${seed} | ${summaries.join(' ; ')}`;
    });

    // ── Check 2: Deal multi-view walk (Detail + List row menu + Kanban) ───────
    await runCheck(ctx, 'random-crm.deal-multiview-walk', async () => {
      const dealRng = ctx.rng.fork('deal-multiview-walk');
      const steps = ctx.walkSteps ?? 6;

      const deal = await ensure(ctx, 'deal', randomDealPayload(dealRng, runId));
      const initialState = createDealModel(deal);
      await openDeal(page, deal, 'PROSPECTING');

      const actions = buildDealActions({
        async advanceFromDetail(s) {
          if (new URL(page.url()).pathname !== `/deals/${s.id}`) {
            await openDeal(page, s, s.stage);
          }
          await exactButton(page, 'Advance Stage').click();
          const next = nextDealStage(s.stage);
          await expectApiStage(api, s.id, next);
          s.stage = next;
          s.view = 'detail';
          return `detail->${next}`;
        },

        async advanceFromListMenu(s) {
          const row = await findDealRow(page, s.name);
          await openRowMenu(page, row, `Actions for ${s.name}`);
          await page.getByRole('menuitem', { name: 'Advance Stage', exact: true }).click();
          const next = nextDealStage(s.stage);
          await expectApiStage(api, s.id, next);
          s.stage = next;
          s.view = 'list';
          return `list->${next}`;
        },

        async advanceFromKanbanMenu(s) {
          await openKanbanBoard(page);
          await expectKanbanCardIn(page, s, s.stage);
          await openKanbanCardMenu(page, s);
          await page.getByRole('menuitem', { name: 'Advance Stage', exact: true }).click();
          const next = nextDealStage(s.stage);
          await expectApiStage(api, s.id, next);
          s.stage = next;
          s.view = 'kanban';
          return `kanban->${next}`;
        },

        async editAmount(s, stepRng) {
          await goto(page, `/deals/${s.id}/edit`);
          const formScope = scopeLocator(page, dealFormSpec.scope);
          await waitUntil(
            () => readField(formScope, dealField('Name')),
            (v) => v === s.name,
            { timeoutMs: 8000, describe: (v) => `edit form Name holds "${v}", expected "${s.name}"` },
          );
          let nextAmount = stepRng.int(10, 500) * 100;
          if (nextAmount === s.amount) nextAmount += 100;
          await fillField(page, formScope, dealField('Amount'), nextAmount);
          await formScope.getByRole('button', { name: 'Update', exact: true }).click();
          await page.waitForURL((u) => u.pathname === `/deals/${s.id}`, { timeout: 15000 });
          await waitUntil(
            () => api.get(`${DEALS_API}/${s.id}`),
            (dto) => Number(dto?.amount) === nextAmount,
            {
              timeoutMs: 8000,
              describe: (dto) => `edited deal amount did not persist ${nextAmount} (got ${dto?.amount})`,
            },
          );
          s.amount = nextAmount;
          s.view = 'detail';
          return `amount=${nextAmount}`;
        },

        async attemptWinRefused(s) {
          await dismissErrorBanners(page);
          if (s.view === 'list') {
            const row = await findDealRow(page, s.name);
            await openRowMenu(page, row, `Actions for ${s.name}`);
            await withNativeDialog(
              page,
              { type: 'confirm', message: `Mark "${s.name}" as Won?` },
              () => page.getByRole('menuitem', { name: 'Mark Won', exact: true }).click(),
            );
          } else if (s.view === 'kanban') {
            await openKanbanBoard(page);
            await expectKanbanCardIn(page, s, s.stage);
            await openKanbanCardMenu(page, s);
            await withNativeDialog(
              page,
              { type: 'confirm', message: `Mark "${s.name}" as Won?` },
              () => page.getByRole('menuitem', { name: 'Mark Won', exact: true }).click(),
            );
          } else {
            if (new URL(page.url()).pathname !== `/deals/${s.id}`) {
              await openDeal(page, s, s.stage);
            }
            await withNativeDialog(
              page,
              { type: 'confirm', message: 'Mark this deal as Won?' },
              () => exactButton(page, 'Won').click(),
            );
          }
          await expectWinRefused(page, api, s.id, s.stage);
          await dismissErrorBanners(page);
          return `win-refused@${s.stage}`;
        },

        async markLost(s, stepRng) {
          const reason = stepRng.pick(DEAL_LOST_REASONS);
          if (s.view === 'list') {
            const row = await findDealRow(page, s.name);
            await openRowMenu(page, row, `Actions for ${s.name}`);
            await page.getByRole('menuitem', { name: 'Mark Lost', exact: true }).click();
          } else if (s.view === 'kanban') {
            await openKanbanBoard(page);
            await expectKanbanCardIn(page, s, s.stage);
            await openKanbanCardMenu(page, s);
            await page.getByRole('menuitem', { name: 'Mark Lost', exact: true }).click();
          } else {
            if (new URL(page.url()).pathname !== `/deals/${s.id}`) {
              await openDeal(page, s, s.stage);
            }
            await exactButton(page, 'Lost').click();
          }
          const dialog = scopeLocator(page, dealLoseForm.scope);
          await dialog.waitFor({ state: 'visible', timeout: 8000 });
          await controlLocator(dialog, dealLoseForm.fields[0]).fill(reason);
          await dialog.getByRole('button', { name: dealLoseForm.submit.name, exact: true }).click();
          await dialog.waitFor({ state: 'hidden', timeout: 8000 });
          await expectApiStage(api, s.id, 'LOST');
          s.stage = 'LOST';
          s.lostReason = reason;
          return `->LOST(${s.view})`;
        },
      });

      const result = await runStateMachineWalk({
        rng: dealRng,
        suiteId: SUITE_ID,
        seed,
        steps,
        initialState,
        actions,
        reloadChance: 0.2,
        async reload(s) {
          await page.reload({ waitUntil: 'domcontentloaded' });
          await page.waitForLoadState('networkidle').catch(() => {});
          if (s.view === 'detail') {
            await page.getByRole('heading', { level: 1 }).filter({ hasText: s.name }).waitFor({ state: 'visible', timeout: 10000 });
          } else if (s.view === 'list') {
            await findDealRow(page, s.name);
          } else if (s.view === 'kanban') {
            await page.locator('.kanban-column').first().waitFor({ state: 'visible', timeout: 10000 });
          }
        },
        async assertInvariants(s) {
          const expectedLabel = stageLabel(s.stage);
          let observedLabel;
          if (s.view === 'detail') {
            observedLabel = await readDealDetailStage(page, expectedLabel);
          } else if (s.view === 'list') {
            observedLabel = await readDealListStage(page, s, expectedLabel);
          } else {
            await expectKanbanCardIn(page, s, s.stage);
            observedLabel = expectedLabel;
          }
          const dto = await api.get(`${DEALS_API}/${s.id}`);
          const verdict = verifyDealMatchesModel(dto, { stageLabel: observedLabel }, s);
          if (!verdict.ok) {
            throw new Error(verdict.problems.join('; '));
          }
        },
      });

      return `seed=${seed} | final=${result.state.stage} | ${formatTranscript(result.transcript)}`;
    });

    // ── Check 3: Randomized CRM list filter / sort / tab exploration ──────────
    await runCheck(ctx, 'random-crm.filter-sort-tab-walk', async () => {
      const exploreRng = ctx.rng.fork('filter-sort-tab-walk');
      const steps = ctx.walkSteps ?? 8;

      const startSurface = exploreRng.pick(CRM_EXPLORATION_SURFACES);
      const initialState = createExplorationModel(startSurface.key);
      await goto(page, startSurface.path);
      await waitForListRendered(page);

      const actions = buildExplorationActions({
        async switchSurface(s, stepRng) {
          const next = stepRng.pick(CRM_EXPLORATION_SURFACES.filter((c) => c.key !== s.surfaceKey));
          await goto(page, next.path);
          s.surfaceKey = next.key;
          s.searchQuery = '';
          s.activeTab = 'All';
          s.sortColumn = null;
          s.visitedSurfaces.add(next.key);
          return next.path;
        },

        async clickTab(s, stepRng) {
          const surface = surfaceByKey(s.surfaceKey);
          const tab = stepRng.pick(surface.tabs.filter((t) => t !== s.activeTab));
          const responded = page.waitForResponse(
            (r) => r.request().method() === 'GET' && r.url().includes(surface.apiPath),
            { timeout: 8000 },
          ).catch(() => null);
          await page.getByRole('tab', { name: tab, exact: true }).click();
          await responded;
          await page.waitForLoadState('networkidle').catch(() => {});
          s.activeTab = tab;
          return `${surface.key}:tab=${tab}`;
        },

        async searchQuery(s, stepRng) {
          const surface = surfaceByKey(s.surfaceKey);
          const query = stepRng.pick(EXPLORATION_SEARCH_QUERIES);
          const expectedFragment = surface.searchMode === 'search-endpoint'
            ? `${surface.apiPath}/search`
            : surface.apiPath;
          const responded = page.waitForResponse(
            (r) => r.request().method() === 'GET' && r.url().includes(expectedFragment),
            { timeout: 8000 },
          ).catch(() => null);
          await searchBox(page, surface.searchPlaceholder).fill(query);
          await responded;
          await page.waitForLoadState('networkidle').catch(() => {});
          s.searchQuery = query;
          return `${surface.key}:q=${query}`;
        },

        async clearSearch(s) {
          const surface = surfaceByKey(s.surfaceKey);
          const responded = page.waitForResponse(
            (r) => r.request().method() === 'GET' && r.url().includes(surface.apiPath),
            { timeout: 8000 },
          ).catch(() => null);
          await exactButton(page, 'Clear search').click();
          await responded;
          await waitUntil(
            () => searchBox(page, surface.searchPlaceholder).inputValue(),
            (v) => v === '',
            { timeoutMs: 6000, describe: (v) => `search input stayed "${v}" after Clear search` },
          );
          await page.waitForLoadState('networkidle').catch(() => {});
          s.searchQuery = '';
          return `${surface.key}:clear`;
        },

        async sortColumn(s, stepRng) {
          const surface = surfaceByKey(s.surfaceKey);
          const col = stepRng.pick(surface.sortable);
          const header = page.getByRole('columnheader', { name: col });
          await header.waitFor({ state: 'visible', timeout: 8000 });
          const responded = page.waitForResponse(
            (r) => r.request().method() === 'GET' && r.url().includes(surface.apiPath),
            { timeout: 8000 },
          ).catch(() => null);
          await header.click();
          await responded;
          await page.waitForLoadState('networkidle').catch(() => {});
          s.sortColumn = col;
          return `${surface.key}:sort=${col}`;
        },
      });

      const result = await runStateMachineWalk({
        rng: exploreRng,
        suiteId: SUITE_ID,
        seed,
        steps,
        initialState,
        actions,
        reloadChance: 0.15,
        async reload(s) {
          const surface = surfaceByKey(s.surfaceKey);
          await page.reload({ waitUntil: 'domcontentloaded' });
          await page.waitForLoadState('networkidle').catch(() => {});
          // Keep model synchronized after reload (only Accounts persists list state in URL).
          s.searchQuery = await searchBox(page, surface.searchPlaceholder).inputValue().catch(() => '');
          if (surface.tabs.length > 0) {
            const active = page.getByRole('tab', { selected: true }).first();
            const label = squash(await active.innerText().catch(() => ''));
            s.activeTab = label || 'All';
          } else {
            s.activeTab = 'All';
          }
          s.sortColumn = null;
        },
        async assertInvariants() {
          await waitForListRendered(page);
        },
      });

      return `seed=${seed} | visited=[${[...result.state.visitedSurfaces].join(',')}] | ${formatTranscript(result.transcript)}`;
    });
  },
};
