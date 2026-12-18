/**
 * Randomized state-machine UAT suite for Quote detail mutations, pricing recalculation,
 * document generation, and approval lifecycle branches.
 *
 * Strictly run-isolated: seeds private pricingCustomer, non-default regional priceBook,
 * randomized products + price-book entries, and quotes tracked in `api.track(...)`.
 * Never touches seeded `DEMO-*` records.
 *
 * Default approval branch pool is teardown-safe (0 residue):
 *   - `reject-reedit-expire`       -> EXPIRED (deletable)
 *   - `approve-send-clone-expire`  -> EXPIRED + tracked DRAFT clone (both deletable)
 *   - `draft-cancel`               -> CANCELLED (deletable)
 * Immutable `approve-send-accept` (ACCEPTED) is included ONLY when `ctx.allowImmutable === true`.
 */
import { goto } from '../../lib/browser.mjs';
import { runCheck, blocked, waitUntil } from '../../lib/health.mjs';
import { scopeLocator, controlLocator, fillField } from '../../lib/fields.mjs';
import { confirmMatDialog } from '../../lib/dialogs.mjs';
import { settleOverlays, dismissSnackbars } from '../../lib/overlays.mjs';
import { blockedReason } from '../../lib/preflight.mjs';
import { selectTab } from '../runners/shell.mjs';
import { ensure } from '../fixtures.mjs';
import { detail, STATUS_LABELS } from '../specs/quotes.mjs';
import { squash } from '../lib/suite-helpers.mjs';
import {
  randomProductPayload,
  randomPricingCustomerPayload,
  randomPriceBookPayload,
  randomQuoteHeaderEdit,
  formatTranscript,
  runStateMachineWalk,
} from '../lib/random.mjs';
import { API, openDetail } from '../workflows/quote-lifecycle.mjs';

const PRICE_BOOKS = '/api/v1/price-books';

export const DRAFT_ACTION_WEIGHTS = Object.freeze({
  'add-line': 3,
  'edit-line': 3,
  'remove-line': 2,
  'edit-header': 2,
  calculate: 3,
  'generate-document': 1,
});

export const SAFE_APPROVAL_BRANCHES = Object.freeze([
  'reject-reedit-expire',
  'approve-send-clone-expire',
  'draft-cancel',
]);

export const IMMUTABLE_APPROVAL_BRANCHES = Object.freeze([
  ...SAFE_APPROVAL_BRANCHES,
  'approve-send-accept',
]);

const APPROVAL_BRANCH_PLANS = Object.freeze({
  'reject-reedit-expire': Object.freeze([
    { name: 'submit', expectedStatus: 'PENDING_APPROVAL' },
    { name: 'reject', expectedStatus: 'DRAFT' },
    { name: 'reedit', expectedStatus: 'DRAFT' },
    { name: 'resubmit', expectedStatus: 'PENDING_APPROVAL' },
    { name: 'approve', expectedStatus: 'APPROVED' },
    { name: 'send', expectedStatus: 'SENT' },
    { name: 'expire', expectedStatus: 'EXPIRED' },
  ]),
  'approve-send-clone-expire': Object.freeze([
    { name: 'submit', expectedStatus: 'PENDING_APPROVAL' },
    { name: 'approve', expectedStatus: 'APPROVED' },
    { name: 'send', expectedStatus: 'SENT' },
    { name: 'clone', expectedStatus: 'SENT' },
    { name: 'expire', expectedStatus: 'EXPIRED' },
  ]),
  'draft-cancel': Object.freeze([
    { name: 'calculate', expectedStatus: 'DRAFT' },
    { name: 'cancel', expectedStatus: 'CANCELLED' },
  ]),
  'approve-send-accept': Object.freeze([
    { name: 'submit', expectedStatus: 'PENDING_APPROVAL' },
    { name: 'approve', expectedStatus: 'APPROVED' },
    { name: 'send', expectedStatus: 'SENT' },
    { name: 'accept', expectedStatus: 'ACCEPTED' },
  ]),
});

const EDITABLE_STATUSES = new Set(['DRAFT', 'REJECTED']);

const actionSpec = (name) => detail.actions.find((a) => a.name === name);
const formSpec = (id) => detail.forms.find((f) => f.id === id);
const card = (page, title) => scopeLocator(page, { kind: 'card', title });
const highlights = (page) => page.locator('.quote-highlights');
const actionBanner = (page) => page.locator('.error-banner[role="alert"]:not(mat-card .error-banner)').first();
const bannerText = async (locator) => squash(await locator.locator('span').first().innerText());
const formatMoney = (amount, currency) =>
  Number(amount).toLocaleString('en-US', { style: 'currency', currency: currency || 'USD' });

/**
 * Build a deterministic, run-isolated region code that fits Quote's `@Size(max = 20)` constraint.
 *
 * @param {string} runId
 * @param {ReturnType<import('../lib/random.mjs').createRng>} rng
 * @returns {string}
 */
export function buildIsolatedRegion(runId, rng) {
  const suffix = String(runId ?? 'RUN').replace(/[^A-Z0-9]/gi, '').slice(-6).toUpperCase();
  const num = rng.int(100, 999);
  return `UAT-${suffix}-Q${num}`;
}

/**
 * Build the 6 weighted state-machine actions for the DRAFT quote walk.
 * Eligibility predicates keep line count within `[1, 5]` (once seeded with >= 1 line).
 *
 * @param {Record<string, Function>} [handlers]
 */
export function buildDraftActions(handlers = {}) {
  const resolveHandler = (camel, kebab) =>
    handlers[camel] ?? handlers[kebab] ?? (async () => kebab);

  return [
    {
      name: 'add-line',
      weight: DRAFT_ACTION_WEIGHTS['add-line'],
      canRun: (state) => Array.isArray(state.lines) && state.lines.length < 5,
      run: (state, rng) => resolveHandler('addLine', 'add-line')(state, rng),
    },
    {
      name: 'edit-line',
      weight: DRAFT_ACTION_WEIGHTS['edit-line'],
      canRun: (state) => Array.isArray(state.lines) && state.lines.length >= 1,
      run: (state, rng) => resolveHandler('editLine', 'edit-line')(state, rng),
    },
    {
      name: 'remove-line',
      weight: DRAFT_ACTION_WEIGHTS['remove-line'],
      canRun: (state) => Array.isArray(state.lines) && state.lines.length >= 2,
      run: (state, rng) => resolveHandler('removeLine', 'remove-line')(state, rng),
    },
    {
      name: 'edit-header',
      weight: DRAFT_ACTION_WEIGHTS['edit-header'],
      canRun: (state) => !state.status || EDITABLE_STATUSES.has(state.status),
      run: (state, rng) => resolveHandler('editHeader', 'edit-header')(state, rng),
    },
    {
      name: 'calculate',
      weight: DRAFT_ACTION_WEIGHTS.calculate,
      canRun: (state) => Array.isArray(state.lines) && state.lines.length >= 1,
      run: (state, rng) => resolveHandler('calculate', 'calculate')(state, rng),
    },
    {
      name: 'generate-document',
      weight: DRAFT_ACTION_WEIGHTS['generate-document'],
      canRun: () => true,
      run: (state, rng) => resolveHandler('generateDocument', 'generate-document')(state, rng),
    },
  ];
}

/**
 * Pick an approval lifecycle branch from the teardown-safe pool by default,
 * adding `approve-send-accept` only when `allowImmutable: true`.
 *
 * @param {ReturnType<import('../lib/random.mjs').createRng>} rng
 * @param {{ allowImmutable?: boolean }} [options]
 * @returns {'reject-reedit-expire' | 'approve-send-clone-expire' | 'draft-cancel' | 'approve-send-accept'}
 */
export function selectApprovalBranch(rng, { allowImmutable = false } = {}) {
  const pool = allowImmutable ? IMMUTABLE_APPROVAL_BRANCHES : SAFE_APPROVAL_BRANCHES;
  return rng.pick(pool);
}

/**
 * Return the ordered step specifications for a chosen approval branch.
 *
 * @param {string} branch
 * @returns {readonly { name: string, expectedStatus: string }[]}
 */
export function getApprovalBranchSteps(branch) {
  const steps = APPROVAL_BRANCH_PLANS[branch];
  if (!steps) {
    throw new Error(`unknown approval branch '${branch}'`);
  }
  return steps;
}

/**
 * Pure reference-model oracle verifying a QuoteDto from `GET /api/v1/quotes/:id`
 * against the expected model state.
 *
 * Checks status, currency, durationInMonths, notes (when set), line count,
 * per-line productExternalId/productName/quantity/listPrice/extendedAmount,
 * and quote totalAmount alignment.
 *
 * @param {Record<string, any> | null | undefined} dto
 * @param {Record<string, any>} model
 * @param {{ tolerance?: number }} [options]
 * @returns {{ ok: boolean, problems: string[] }}
 */
export function verifyQuoteMatchesModel(dto, model, { tolerance = 0.02 } = {}) {
  const problems = [];
  if (!dto || typeof dto !== 'object') {
    return { ok: false, problems: ['quote DTO is missing or not an object'] };
  }
  if (!model || typeof model !== 'object') {
    return { ok: false, problems: ['reference model is missing or not an object'] };
  }

  if (model.status !== undefined && dto.status !== model.status) {
    problems.push(`status mismatch: API=${dto.status}, model=${model.status}`);
  }
  if (model.currency !== undefined) {
    const actualCur = String(dto.currency ?? '').toUpperCase();
    const expectedCur = String(model.currency).toUpperCase();
    if (actualCur !== expectedCur) {
      problems.push(`currency mismatch: API=${actualCur || '(empty)'}, model=${expectedCur}`);
    }
  }
  if (model.durationInMonths !== undefined && Number(dto.durationInMonths) !== Number(model.durationInMonths)) {
    problems.push(`durationInMonths mismatch: API=${dto.durationInMonths}, model=${model.durationInMonths}`);
  }
  if (model.notes !== undefined && String(dto.notes ?? '') !== String(model.notes)) {
    problems.push(`notes mismatch: API="${dto.notes ?? ''}", model="${model.notes}"`);
  }

  if (Array.isArray(model.lines)) {
    const actualLines = Array.isArray(dto.lineItems) ? dto.lineItems : [];
    if (actualLines.length !== model.lines.length) {
      problems.push(`line count mismatch: API=${actualLines.length}, model=${model.lines.length}`);
    } else {
      for (let i = 0; i < model.lines.length; i++) {
        const exp = model.lines[i];
        const act = exp.id != null
          ? actualLines.find((line) => String(line.id) === String(exp.id))
          : actualLines[i];
        if (!act) {
          problems.push(`line[${i}] missing in API (expected id=${exp.id})`);
          continue;
        }
        if (exp.productExternalId !== undefined && String(act.productExternalId) !== String(exp.productExternalId)) {
          problems.push(`line[${i}] productExternalId mismatch: API=${act.productExternalId}, model=${exp.productExternalId}`);
        }
        if (exp.productName !== undefined && String(act.productName ?? '') !== String(exp.productName)) {
          problems.push(`line[${i}] productName mismatch: API="${act.productName ?? ''}", model="${exp.productName}"`);
        }
        if (exp.quantity !== undefined && Number(act.quantity) !== Number(exp.quantity)) {
          problems.push(`line[${i}] quantity mismatch: API=${act.quantity}, model=${exp.quantity}`);
        }

        const isPricedLine = Boolean(model.calculated || exp.priced);
        if (exp.catalogListPrice !== undefined && isPricedLine) {
          const actPrice = Number(act.listPrice);
          if (!Number.isFinite(actPrice) || Math.abs(actPrice - Number(exp.catalogListPrice)) > tolerance) {
            problems.push(`line[${i}] priced listPrice mismatch: API=${act.listPrice}, priceBook=${exp.catalogListPrice}`);
          }
        } else if (exp.listPrice !== undefined && !isPricedLine) {
          const actPrice = Number(act.listPrice);
          if (!Number.isFinite(actPrice) || Math.abs(actPrice - Number(exp.listPrice)) > tolerance) {
            problems.push(`line[${i}] listPrice mismatch: API=${act.listPrice}, model=${exp.listPrice}`);
          }
        }

        if (act.extendedAmount !== undefined && act.extendedAmount !== null) {
          const actExt = Number(act.extendedAmount);
          if (!Number.isFinite(actExt) || actExt < 0) {
            problems.push(`line[${i}] extendedAmount invalid: ${act.extendedAmount}`);
          } else if (exp.extendedAmount !== undefined) {
            if (Math.abs(actExt - Number(exp.extendedAmount)) > tolerance) {
              problems.push(`line[${i}] extendedAmount mismatch: API=${actExt}, model=${exp.extendedAmount}`);
            }
          } else if (!isPricedLine && exp.listPrice !== undefined && exp.quantity !== undefined) {
            const expectedExt = Number(exp.listPrice) * Number(exp.quantity);
            if (Math.abs(actExt - expectedExt) > tolerance) {
              problems.push(`line[${i}] extendedAmount mismatch: API=${actExt}, expected=${expectedExt}`);
            }
          }
        }
      }

      if (actualLines.length > 0 && dto.totalAmount !== undefined && dto.totalAmount !== null) {
        const total = Number(dto.totalAmount);
        if (!Number.isFinite(total)) {
          problems.push(`totalAmount is not finite: ${dto.totalAmount}`);
        } else {
          if (model.calculated && total <= 0) {
            problems.push(`calculated totalAmount must be > 0 (got ${dto.totalAmount})`);
          }
          if (model.expectedTotal !== undefined && Math.abs(total - Number(model.expectedTotal)) > tolerance) {
            problems.push(`totalAmount mismatch: API=${total}, model=${model.expectedTotal}`);
          }
          if (actualLines.every((l) => l.extendedAmount !== undefined && l.extendedAmount !== null)) {
            const sumExtended = actualLines.reduce((sum, l) => sum + Number(l.extendedAmount), 0);
            if (model.calculated) {
              if (Math.abs(total - sumExtended) > tolerance) {
                problems.push(`calculated totalAmount (${total}) != sum(line.extendedAmount) (${sumExtended})`);
              }
            } else {
              const sumDiscount = actualLines.reduce((sum, l) => sum + Number(l.discountAmount ?? 0), 0);
              const expectedDraftTotal = sumExtended - sumDiscount;
              if (Math.abs(total - expectedDraftTotal) > tolerance) {
                problems.push(`draft totalAmount (${total}) != sum(extended - discount) (${expectedDraftTotal})`);
              }
            }
          }
        }
      }
    }
  }

  return { ok: problems.length === 0, problems };
}

/* ------------------------------------------------------------------ UI & API helpers */

function requirePreflight(ctx, keys) {
  for (const key of keys) {
    const why = blockedReason(ctx.preflight, key);
    if (why) throw blocked(why);
  }
}

async function seedQuoteFixture(ctx, rng, { productCount = 3 } = {}) {
  const region = buildIsolatedRegion(ctx.runId, rng);
  const pricingCustomer = await ensure(ctx, 'pricingCustomer', randomPricingCustomerPayload(rng, ctx.runId));
  const priceBook = await ensure(
    ctx,
    'priceBook',
    randomPriceBookPayload(rng, ctx.runId, { region, currency: 'USD', isDefault: false }),
  );

  const products = [];
  for (let i = 0; i < productCount; i++) {
    const prodPayload = randomProductPayload(rng, ctx.runId);
    const product = await ensure(ctx, 'product', prodPayload);
    const entryPath = `${PRICE_BOOKS}/${priceBook.id}/entries`;
    const listPrice = Number(product.listPrice ?? prodPayload.listPrice ?? 25);
    const entry = await ctx.api.post(entryPath, {
      productExternalId: String(product.id),
      listPrice,
      currency: product.currency || 'USD',
    });
    if (entry?.id === undefined) {
      throw new Error(`price book entry for product ${product.id} was created without an id`);
    }
    ctx.api.track('priceBookEntry', entry.id, `${entryPath}/${entry.id}`);
    products.push({ ...product, listPrice });
  }

  const initialDuration = rng.pick([12, 24, 36]);
  const quote = await ensure(ctx, 'quote', {
    customerExternalId: pricingCustomer.externalId,
    region: priceBook.region,
    currency: 'USD',
    durationInMonths: initialDuration,
    description: 'Randomized quote walk fixture',
  });

  const starterProduct = products[0];
  const initialQty = rng.int(1, 5);
  const initialPrice = Number(starterProduct.listPrice);
  const createdLine = await ctx.api.post(`${API}/${quote.id}/line-items`, {
    productExternalId: String(starterProduct.id),
    productName: starterProduct.name,
    listPrice: initialPrice,
    quantity: initialQty,
  });

  const initialDto = await ctx.api.get(`${API}/${quote.id}`);
  const persistedLine = (initialDto.lineItems ?? []).find((l) => String(l.id) === String(createdLine?.id))
    ?? (initialDto.lineItems ?? [])[0];
  if (!persistedLine) {
    throw new Error(`seeded quote ${quote.id} has no persisted initial line item`);
  }

  return { pricingCustomer, priceBook, products, quote: initialDto, initialLine: persistedLine };
}

async function reloadQuoteDetail(page) {
  await page.reload({ waitUntil: 'domcontentloaded' });
  await page.getByRole('heading', { level: 1 }).first().waitFor({ state: 'visible', timeout: 15000 });
  await page.locator('[data-testid="quote-more-actions"]').waitFor({ state: 'visible', timeout: 15000 });
  await dismissSnackbars(page).catch(() => {});
}

async function openMenu(page) {
  await page.locator('[data-testid="quote-more-actions"]').click();
  await page.getByRole('menu').waitFor({ state: 'visible' });
}

async function triggerAction(page, spec) {
  if (spec.in === 'menu') {
    await openMenu(page);
    await page.getByRole('menuitem', { name: spec.name, exact: true }).click();
  } else {
    await page.getByRole('button', { name: spec.name, exact: true }).first().click();
  }
}

async function assertStatusBadgeMatchesApi(ctx, id, expectedStatus) {
  const dto = await waitUntil(
    () => ctx.api.get(`${API}/${id}`),
    (q) => q.status === expectedStatus,
    {
      timeoutMs: 8000,
      intervalMs: 250,
      describe: (q) => `API status is ${q?.status}, expected ${expectedStatus}`,
    },
  );
  const badge = ctx.page.locator('.quote-highlights app-status-badge').first();
  await badge.waitFor({ state: 'visible', timeout: 8000 });
  const wantLabel = STATUS_LABELS[expectedStatus];
  await waitUntil(
    async () => squash(await badge.innerText()),
    (text) => text === wantLabel,
    {
      timeoutMs: 8000,
      describe: (text) => `UI status badge is "${text}", expected "${wantLabel}" (API=${dto.status})`,
    },
  );
  return dto;
}

async function runPostTransition(ctx, id, verb, expectedStatus, act) {
  const { page } = ctx;
  const responded = page.waitForResponse(
    (r) => r.url().includes(`${API}/${id}/${verb}`) && r.request().method() === 'POST',
    { timeout: 15000 },
  ).catch(() => null);
  await act();
  const response = await responded;
  if (!response) throw new Error(`no POST ${API}/${id}/${verb} was sent`);
  if (!response.ok()) {
    const said = await actionBanner(page).waitFor({ state: 'visible', timeout: 4000 })
      .then(() => bannerText(actionBanner(page))).catch(() => '(no banner)');
    await dismissSnackbars(page);
    throw new Error(`${verb} -> HTTP ${response.status()}; banner: "${said}"`);
  }
  await dismissSnackbars(page).catch(() => {});
  return assertStatusBadgeMatchesApi(ctx, id, expectedStatus);
}

async function clickCalculateAndVerify(ctx, quoteId) {
  const { page, api } = ctx;
  await dismissSnackbars(page).catch(() => {});
  const responded = page.waitForResponse(
    (r) => r.url().includes(`${API}/${quoteId}/calculate`) && r.request().method() === 'POST',
    { timeout: 30000 },
  ).catch(() => null);
  await triggerAction(page, actionSpec('Calculate'));
  const response = await responded;
  if (!response) throw new Error('Calculate sent no POST request');
  if (!response.ok()) {
    const said = await actionBanner(page).waitFor({ state: 'visible', timeout: 4000 })
      .then(() => bannerText(actionBanner(page))).catch(() => '(no banner)');
    await dismissSnackbars(page);
    throw new Error(`Calculate -> HTTP ${response.status()}; banner: "${said}"`);
  }
  const dto = await api.get(`${API}/${quoteId}`);
  if (!(Number(dto.totalAmount) > 0)) {
    throw new Error(`Calculate returned 2xx but totalAmount is ${dto.totalAmount}`);
  }
  const money = formatMoney(dto.totalAmount, dto.currency);
  await waitUntil(
    async () => squash(await highlights(page).innerText()),
    (text) => text.includes(money),
    {
      timeoutMs: 8000,
      describe: (text) => `highlights did not render calculated total ${money}: "${text.slice(0, 140)}"`,
    },
  );
  return dto;
}

async function applyHeaderEditInUi(page, quoteId, patch) {
  const spec = formSpec('header');
  const scope = scopeLocator(page, spec.scope);
  await scope.getByRole('button', { name: spec.open.action, exact: true }).click();
  await controlLocator(scope, spec.fields[0]).waitFor({ state: 'visible', timeout: 8000 });

  const currencyField = spec.fields.find((f) => f.label === 'Currency');
  const durationField = spec.fields.find((f) => f.label === 'Duration (months)');
  const notesField = spec.fields.find((f) => f.label === 'Notes');

  if (patch.currency !== undefined) await fillField(page, scope, currencyField, patch.currency);
  if (patch.durationInMonths !== undefined) await fillField(page, scope, durationField, patch.durationInMonths);
  if (patch.notes !== undefined) await fillField(page, scope, notesField, patch.notes);

  const responded = page.waitForResponse(
    (r) => new URL(r.url()).pathname === `${API}/${quoteId}` && r.request().method() === 'PUT',
    { timeout: 15000 },
  ).catch(() => null);
  await scope.getByRole('button', { name: spec.submit.name, exact: true }).click();
  const response = await responded;
  if (!response) throw new Error('header Save sent no PUT request');
  if (!response.ok()) {
    const headerBanner = scope.locator('.error-banner[role="alert"]');
    const said = await headerBanner.waitFor({ state: 'visible', timeout: 4000 })
      .then(() => bannerText(headerBanner)).catch(() => '(no banner)');
    throw new Error(`header Save -> HTTP ${response.status()}; banner: "${said}"`);
  }
  await scope.getByRole('button', { name: spec.open.action, exact: true }).waitFor({ state: 'visible', timeout: 10000 });
  await dismissSnackbars(page).catch(() => {});
}

async function decidePendingApprovalInUi(ctx, quoteId, verb, reason) {
  const { api, page } = ctx;
  if (!api.ledger.some((row) => row.type === 'quote' && String(row.id) === String(quoteId))) {
    throw new Error(`quote ${quoteId} is not tracked in this run ledger`);
  }
  const pending = await waitUntil(
    async () => (await api.get(`${API}/${quoteId}/approvals`)).find((row) => row.status === 'PENDING'),
    (row) => Boolean(row?.id),
    {
      timeoutMs: 8000,
      intervalMs: 250,
      describe: () => `missing PENDING approval for quote ${quoteId}`,
    },
  );
  await goto(page, '/approvals');
  const actionBtn = page.getByRole('button', { name: `${verb} approval #${pending.id} for quote ${quoteId}`, exact: true });
  await actionBtn.waitFor({ state: 'visible', timeout: 15000 });
  await actionBtn.click();

  const dialog = page.getByRole('dialog').filter({ hasText: `${verb} request` });
  await dialog.waitFor({ state: 'visible', timeout: 8000 });
  if (verb === 'Reject' && reason) {
    await dialog.getByRole('textbox', { name: 'Reason (optional)' }).fill(reason);
  }
  await dialog.getByRole('button', { name: verb, exact: true }).click();
  await dialog.waitFor({ state: 'hidden', timeout: 10000 });

  const wantStatus = verb === 'Approve' ? 'APPROVED' : 'DRAFT';
  const wantApprovalState = verb === 'Approve' ? 'APPROVED' : 'REJECTED';
  await waitUntil(
    () => api.get(`${API}/${quoteId}`),
    (q) => q.status === wantStatus && q.approvalState === wantApprovalState,
    {
      timeoutMs: 10000,
      intervalMs: 250,
      describe: (q) => `after ${verb}, quote ${quoteId} is status=${q?.status} approvalState=${q?.approvalState}`,
    },
  );
  await openDetail(page, quoteId);
  return assertStatusBadgeMatchesApi(ctx, quoteId, wantStatus);
}

/* ------------------------------------------------------------------ Live checks */

async function findLineRowInUi(page, quoteId, api, target, expectedCount) {
  const rows = page.locator('[data-testid="quote-lines-table"] .line-row:not(.line-head)');
  await waitUntil(() => rows.count(), (c) => c === expectedCount, {
    timeoutMs: 8000,
    describe: (c) => `line row count is ${c}, expected ${expectedCount}`,
  });
  const dto = await api.get(`${API}/${quoteId}`);
  const uiIdx = (dto.lineItems ?? []).findIndex((l) => String(l.id) === String(target.id));
  if (uiIdx < 0) {
    throw new Error(`target line ${target.id} ("${target.productName}") not found in GET ${API}/${quoteId}`);
  }
  const row = rows.nth(uiIdx);
  await waitUntil(
    async () => {
      const hasSelect = await row.locator('.select-col').count();
      const cells = row.locator('[role="cell"]');
      return squash(await cells.nth(hasSelect + 1).innerText());
    },
    (nameText) => nameText === target.productName,
    {
      timeoutMs: 8000,
      describe: (nameText) => `UI row[${uiIdx}] shows "${nameText}", expected "${target.productName}" (id=${target.id})`,
    },
  );
  return { rows, row };
}

function syncPricedLinesFromDto(state, dto) {
  state.calculated = true;
  for (const line of state.lines) {
    const dtoLine = (dto.lineItems ?? []).find((l) => String(l.id) === String(line.id));
    if (dtoLine) {
      line.priced = true;
      line.listPrice = Number(dtoLine.listPrice);
      line.extendedAmount = Number(dtoLine.extendedAmount);
    }
  }
}

async function runDraftMutationsWalk(ctx) {
  const { page, api } = ctx;
  requirePreflight(ctx, ['product', 'pricebook', 'pricing', 'pricingExecute']);

  const walkRng = ctx.rng.fork('draft-mutations-and-reprice-walk');
  const { products, quote, initialLine } = await seedQuoteFixture(ctx, walkRng, { productCount: 3 });

  const addSpec = formSpec('add-line');
  const editSpec = formSpec('edit-line');
  const docSpec = formSpec('documents');

  const initialState = {
    quoteId: quote.id,
    status: quote.status,
    currency: quote.currency || 'USD',
    durationInMonths: Number(quote.durationInMonths),
    notes: quote.notes ?? undefined,
    calculated: false,
    documentsCount: 0,
    lineEditSeq: 1,
    products,
    lines: [
      {
        id: initialLine.id,
        productExternalId: String(initialLine.productExternalId),
        baseProductName: products[0].name,
        productName: initialLine.productName,
        quantity: Number(initialLine.quantity),
        listPrice: Number(initialLine.listPrice),
        catalogListPrice: Number(products[0].listPrice),
        extendedAmount: Number(initialLine.extendedAmount),
        priced: false,
      },
    ],
  };

  await openDetail(page, quote.id);

  const actions = buildDraftActions({
    addLine: async (state, rng) => {
      await selectTab(page, 'Lines');
      const product = rng.pick(state.products);
      const quantity = rng.int(1, 8);
      const listPrice = Number(product.listPrice);
      state.lineEditSeq += 1;
      const productName = `${product.name} #L${state.lineEditSeq}`;
      const addScope = scopeLocator(page, addSpec.scope);

      const values = {
        'Product external ID': String(product.id),
        'Product name': productName,
        'List price': listPrice,
        Quantity: quantity,
        Notes: `UAT walk add #${state.lineEditSeq}`,
      };
      for (const field of addSpec.fields) {
        await fillField(page, addScope, field, values[field.label]);
      }

      const responded = page.waitForResponse(
        (r) => r.url().includes(`${API}/${state.quoteId}/line-items`) && r.request().method() === 'POST',
        { timeout: 15000 },
      ).catch(() => null);
      const repriced = page.waitForResponse(
        (r) => r.url().includes(`${API}/${state.quoteId}/calculate`) && r.request().method() === 'POST',
        { timeout: 20000 },
      ).catch(() => null);
      await addScope.getByRole('button', { name: addSpec.submit.name, exact: true }).click();
      const response = await responded;
      if (!response) throw new Error('Add line sent no POST request');
      if (!response.ok()) {
        throw new Error(`Add line -> HTTP ${response.status()}`);
      }
      // DRG-449: flat DRAFT quotes auto-reprice after every line mutation. Wait for it to settle.
      const repriceResp = await repriced;
      if (repriceResp && !repriceResp.ok()) {
        throw new Error(`Add line auto-reprice -> HTTP ${repriceResp.status()}`);
      }

      const updatedDto = await api.get(`${API}/${state.quoteId}`);
      const knownIds = new Set(state.lines.map((l) => String(l.id)));
      const createdLine = (updatedDto.lineItems ?? []).find((l) => !knownIds.has(String(l.id)));
      if (!createdLine) {
        throw new Error('Add line succeeded but no new line item appeared in GET /quotes/:id');
      }

      state.lines.push({
        id: createdLine.id,
        productExternalId: String(product.id),
        baseProductName: product.name,
        productName,
        quantity,
        listPrice,
        catalogListPrice: listPrice,
        extendedAmount: Number((listPrice * quantity).toFixed(2)),
        priced: false,
      });
      if (repriceResp) {
        syncPricedLinesFromDto(state, updatedDto);
      } else {
        state.calculated = false;
      }
      return `line=${createdLine.id} qty=${quantity}`;
    },

    editLine: async (state, rng) => {
      await selectTab(page, 'Lines');
      const idx = rng.int(0, state.lines.length - 1);
      const target = state.lines[idx];
      let newQty = rng.int(1, 10);
      if (newQty === target.quantity) newQty = (newQty % 10) + 1;
      const newPrice = Number((rng.int(2000, 35000) / 100).toFixed(2));
      state.lineEditSeq += 1;
      const newName = `${target.baseProductName} #E${state.lineEditSeq}`;

      const { row } = await findLineRowInUi(page, state.quoteId, api, target, state.lines.length);
      await row.getByRole('button', { name: editSpec.open.action, exact: true }).click();
      await controlLocator(row, editSpec.fields[0]).waitFor({ state: 'visible', timeout: 8000 });

      const values = {
        Name: newName,
        Qty: newQty,
        'List price': newPrice,
      };
      for (const field of editSpec.fields) {
        await fillField(page, row, field, values[field.label]);
      }

      const responded = page.waitForResponse(
        (r) => r.url().includes(`${API}/${state.quoteId}/line-items/${target.id}`) && r.request().method() === 'PUT',
        { timeout: 15000 },
      ).catch(() => null);
      const repriced = page.waitForResponse(
        (r) => r.url().includes(`${API}/${state.quoteId}/calculate`) && r.request().method() === 'POST',
        { timeout: 20000 },
      ).catch(() => null);
      await row.getByRole('button', { name: editSpec.submit.name, exact: true }).click();
      const response = await responded;
      if (!response) throw new Error(`edit-line sent no PUT for line ${target.id}`);
      if (!response.ok()) {
        throw new Error(`edit-line -> HTTP ${response.status()}`);
      }
      const repriceResp = await repriced;
      if (repriceResp && !repriceResp.ok()) {
        throw new Error(`edit-line auto-reprice -> HTTP ${repriceResp.status()}`);
      }
      await waitUntil(
        () => page.locator('[data-testid="quote-lines-table"] .line-row:not(.line-head) input[matinput]').count(),
        (count) => count === 0,
        {
          timeoutMs: 10000,
          describe: (count) => `inline edit form remained open (${count} inputs visible)`,
        },
      );

      target.productName = newName;
      target.quantity = newQty;
      target.listPrice = newPrice;
      target.extendedAmount = Number((newPrice * newQty).toFixed(2));
      target.priced = false;
      if (repriceResp) {
        const pricedDto = await api.get(`${API}/${state.quoteId}`);
        syncPricedLinesFromDto(state, pricedDto);
      } else {
        state.calculated = false;
      }
      return `line=${target.id} qty=${newQty}`;
    },

    removeLine: async (state, rng) => {
      await selectTab(page, 'Lines');
      const idx = rng.int(0, state.lines.length - 1);
      const target = state.lines[idx];
      const { rows, row } = await findLineRowInUi(page, state.quoteId, api, target, state.lines.length);
      const responded = page.waitForResponse(
        (r) => r.url().includes(`${API}/${state.quoteId}/line-items/${target.id}`) && r.request().method() === 'DELETE',
        { timeout: 15000 },
      ).catch(() => null);
      const repriced = page.waitForResponse(
        (r) => r.url().includes(`${API}/${state.quoteId}/calculate`) && r.request().method() === 'POST',
        { timeout: 20000 },
      ).catch(() => null);
      await row.getByRole('button', { name: 'Remove', exact: true }).click();
      const response = await responded;
      if (!response) throw new Error(`remove-line sent no DELETE for line ${target.id}`);
      if (!response.ok()) {
        throw new Error(`remove-line -> HTTP ${response.status()}`);
      }
      const repriceResp = await repriced;
      if (repriceResp && !repriceResp.ok()) {
        throw new Error(`remove-line auto-reprice -> HTTP ${repriceResp.status()}`);
      }
      state.lines.splice(idx, 1);
      if (repriceResp) {
        const pricedDto = await api.get(`${API}/${state.quoteId}`);
        syncPricedLinesFromDto(state, pricedDto);
      } else {
        state.calculated = false;
      }
      await waitUntil(() => rows.count(), (c) => c === state.lines.length, {
        timeoutMs: 8000,
        describe: (c) => `after remove-line, UI still shows ${c} rows (expected ${state.lines.length})`,
      });
      return `removed=${target.id}`;
    },

    editHeader: async (state, rng) => {
      const patch = randomQuoteHeaderEdit(rng);
      await applyHeaderEditInUi(page, state.quoteId, patch);
      state.currency = patch.currency;
      state.durationInMonths = patch.durationInMonths;
      state.notes = patch.notes;
      return `${patch.currency}/${patch.durationInMonths}m`;
    },

    calculate: async (state) => {
      const dto = await clickCalculateAndVerify(ctx, state.quoteId);
      syncPricedLinesFromDto(state, dto);
      return `total=${dto.totalAmount} ${dto.currency}`;
    },

    generateDocument: async (state, rng) => {
      await selectTab(page, 'Documents');
      const scope = scopeLocator(page, docSpec.scope);
      const choice = rng.pick(docSpec.fields[0].options);
      await fillField(page, scope, docSpec.fields[0], choice.label);
      const responded = page.waitForResponse(
        (r) => r.url().includes(`${API}/${state.quoteId}/documents/generate`) && r.request().method() === 'POST',
        { timeout: 30000 },
      ).catch(() => null);
      await scope.getByRole('button', { name: docSpec.submit.name, exact: true }).click();
      const response = await responded;
      if (!response) throw new Error('generate-document sent no POST request');
      if (!response.ok()) {
        const docBanner = scope.locator('.error-banner[role="alert"]');
        const said = await docBanner.waitFor({ state: 'visible', timeout: 4000 })
          .then(() => bannerText(docBanner)).catch(() => '(no banner)');
        throw new Error(`generate-document -> HTTP ${response.status()}; banner: "${said}"`);
      }
      state.documentsCount += 1;
      await waitUntil(
        async () => (await api.get(`${API}/${state.quoteId}/documents`)).length,
        (count) => count === state.documentsCount,
        {
          timeoutMs: 8000,
          describe: (count) => `documents API count is ${count}, expected ${state.documentsCount}`,
        },
      );
      await waitUntil(
        () => scope.locator('.doc-row:not(.doc-head)').count(),
        (count) => count === state.documentsCount,
        {
          timeoutMs: 8000,
          describe: (count) => `documents UI row count is ${count}, expected ${state.documentsCount}`,
        },
      );
      await selectTab(page, 'Lines');
      return `${choice.value} (#${state.documentsCount})`;
    },
  });

  const walk = await runStateMachineWalk({
    rng: walkRng,
    suiteId: 'random-quote-walk',
    seed: ctx.seed,
    steps: ctx.walkSteps ?? 8,
    initialState,
    actions,
    reload: () => reloadQuoteDetail(page),
    reloadChance: 0.25,
    assertInvariants: async (state) => {
      const dto = await api.get(`${API}/${state.quoteId}`);
      const verified = verifyQuoteMatchesModel(dto, state);
      if (!verified.ok) {
        throw new Error(`model mismatch: ${verified.problems.join('; ')}`);
      }

      await selectTab(page, 'Lines');
      const rows = page.locator('[data-testid="quote-lines-table"] .line-row:not(.line-head)');
      await waitUntil(() => rows.count(), (count) => count === state.lines.length, {
        timeoutMs: 8000,
        describe: (count) => `UI line row count is ${count}, expected ${state.lines.length}`,
      });

      const expectedByName = new Map(state.lines.map((l) => [l.productName, String(l.quantity)]));
      await waitUntil(
        async () => {
          const count = await rows.count();
          const observed = [];
          for (let i = 0; i < count; i++) {
            const row = rows.nth(i);
            const hasSelect = await row.locator('.select-col').count();
            const cells = row.locator('[role="cell"]');
            const nameText = squash(await cells.nth(hasSelect + 1).innerText());
            const qtyText = squash(await cells.nth(hasSelect + 2).innerText());
            observed.push({ name: nameText, qty: qtyText });
          }
          return observed;
        },
        (observed) =>
          observed.length === expectedByName.size
          && observed.every((entry) => expectedByName.get(entry.name) === entry.qty),
        {
          timeoutMs: 8000,
          describe: (observed) =>
            `UI lines [${observed.map((o) => `${o.name}=${o.qty}`).join(', ')}] != model [${state.lines.map((l) => `${l.productName}=${l.quantity}`).join(', ')}]`,
        },
      );
    },
  });

  return `seed=${ctx.seed} lines=${walk.state.lines.length} docs=${walk.state.documentsCount} | ${formatTranscript(walk.transcript)}`;
}

async function runApprovalBranchWalk(ctx) {
  const { page, api } = ctx;
  const branchRng = ctx.rng.fork('approval-branch-walk');
  const branch = selectApprovalBranch(branchRng, { allowImmutable: Boolean(ctx.allowImmutable) });
  const plan = getApprovalBranchSteps(branch);

  requirePreflight(ctx, ['product', 'pricebook', 'pricing', 'pricingExecute']);
  if (branch !== 'draft-cancel') {
    requirePreflight(ctx, ['configValidate', 'approvalsBff']);
  }

  const { quote } = await seedQuoteFixture(ctx, branchRng, { productCount: 1 });
  if (branch !== 'draft-cancel') {
    await api.post(`${API}/${quote.id}/calculate`);
  }
  await openDetail(page, quote.id);

  const state = {
    quoteId: quote.id,
    branch,
    stepIndex: 0,
    expectedStatus: 'DRAFT',
    cloneId: null,
  };

  const stepHandlers = {
    submit: async (s) => {
      await runPostTransition(ctx, s.quoteId, 'approvals', 'PENDING_APPROVAL', () =>
        triggerAction(page, actionSpec('Submit')),
      );
      return 'PENDING_APPROVAL';
    },
    resubmit: async (s) => {
      await runPostTransition(ctx, s.quoteId, 'approvals', 'PENDING_APPROVAL', () =>
        triggerAction(page, actionSpec('Submit')),
      );
      return 'PENDING_APPROVAL';
    },
    reject: async (s) => {
      await decidePendingApprovalInUi(ctx, s.quoteId, 'Reject', `UAT randomized rejection (seed=${ctx.seed})`);
      return 'DRAFT(REJECTED)';
    },
    reedit: async (s, rng) => {
      const patch = randomQuoteHeaderEdit(rng);
      await applyHeaderEditInUi(page, s.quoteId, {
        durationInMonths: patch.durationInMonths,
        notes: patch.notes,
      });
      await clickCalculateAndVerify(ctx, s.quoteId);
      return `reedit/${patch.durationInMonths}m+calc`;
    },
    approve: async (s) => {
      await decidePendingApprovalInUi(ctx, s.quoteId, 'Approve');
      return 'APPROVED';
    },
    send: async (s) => {
      await runPostTransition(ctx, s.quoteId, 'send', 'SENT', () =>
        triggerAction(page, actionSpec('Send')),
      );
      return 'SENT';
    },
    clone: async (s) => {
      const spec = actionSpec('Clone');
      await triggerAction(page, spec);
      await confirmMatDialog(page, {
        title: spec.confirm.title,
        message: spec.confirm.message,
        click: spec.confirm.confirmText,
      });
      await page.waitForURL(
        (url) => spec.effect.navigate.test(url.pathname) && url.pathname !== `/quotes/${s.quoteId}`,
        { timeout: 15000 },
      );
      const cloneId = page.url().match(spec.effect.navigate)[1];
      api.track('quote', cloneId, `${API}/${cloneId}`);
      s.cloneId = cloneId;
      const cloneDto = await api.get(`${API}/${cloneId}`);
      if (cloneDto.status !== 'DRAFT') {
        throw new Error(`cloned quote ${cloneId} has status ${cloneDto.status}, expected DRAFT`);
      }
      if ((cloneDto.lineItems ?? []).length !== 1) {
        throw new Error(`cloned quote ${cloneId} has ${(cloneDto.lineItems ?? []).length} lines, expected 1`);
      }
      await openDetail(page, s.quoteId);
      await settleOverlays(page);
      return `clone=${cloneId}`;
    },
    expire: async (s) => {
      const spec = actionSpec('Expire');
      await runPostTransition(ctx, s.quoteId, 'expire', 'EXPIRED', async () => {
        await triggerAction(page, spec);
        await confirmMatDialog(page, {
          title: spec.confirm.title,
          message: spec.confirm.message,
          click: spec.confirm.confirmText,
        });
      });
      return 'EXPIRED';
    },
    calculate: async (s) => {
      const dto = await clickCalculateAndVerify(ctx, s.quoteId);
      return `total=${dto.totalAmount}`;
    },
    cancel: async (s) => {
      const spec = actionSpec('Cancel quote');
      await runPostTransition(ctx, s.quoteId, 'cancel', 'CANCELLED', async () => {
        await triggerAction(page, spec);
        await confirmMatDialog(page, {
          title: spec.confirm.title,
          message: spec.confirm.message,
          click: spec.confirm.confirmText,
        });
      });
      const hint = squash(await card(page, 'Quote header').locator('.hint').innerText());
      if (hint !== 'Header edit is available only for DRAFT or REJECTED quotes.') {
        throw new Error(`cancelled quote header hint is "${hint}"`);
      }
      return 'CANCELLED';
    },
    accept: async (s) => {
      await runPostTransition(ctx, s.quoteId, 'accept', 'ACCEPTED', () =>
        triggerAction(page, actionSpec('Accept')),
      );
      return 'ACCEPTED';
    },
  };

  const actions = plan.map((stepSpec, idx) => ({
    name: stepSpec.name,
    weight: 1,
    canRun: (s) => s.stepIndex === idx,
    run: async (s, rng) => {
      const detailText = await stepHandlers[stepSpec.name](s, rng);
      s.expectedStatus = stepSpec.expectedStatus;
      s.stepIndex += 1;
      return detailText;
    },
  }));

  const walk = await runStateMachineWalk({
    rng: branchRng,
    suiteId: 'random-quote-walk',
    seed: ctx.seed,
    steps: plan.length,
    initialState: state,
    actions,
    reload: () => reloadQuoteDetail(page),
    reloadChance: 0.45,
    assertInvariants: async (s) => {
      await assertStatusBadgeMatchesApi(ctx, s.quoteId, s.expectedStatus);
    },
  });

  const cloneInfo = walk.state.cloneId ? ` clone=${walk.state.cloneId}` : '';
  return `seed=${ctx.seed} branch=${branch}${cloneInfo} | ${formatTranscript(walk.transcript)}`;
}

export default {
  id: 'random-quote-walk',
  backend: 'quote',
  random: true,

  async run(ctx) {
    await runCheck(ctx, 'random-quote.draft-mutations-and-reprice-walk', () => runDraftMutationsWalk(ctx));
    await runCheck(ctx, 'random-quote.approval-branch-walk', () => runApprovalBranchWalk(ctx));
  },
};
