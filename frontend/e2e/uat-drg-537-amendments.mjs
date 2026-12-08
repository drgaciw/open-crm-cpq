#!/usr/bin/env node
/**
 * DRG-537 ([UI-CPQ] Amend-First Contract Amendments UI) Real Chromium Playwright Acceptance Harness.
 *
 * Strictly separates:
 *   --mode=mock  ("MOCKED_TRANSPORT_PROOF") — deterministic Playwright page.route interception
 *                against an isolated local Angular dev server (never hits real backend services).
 *   --mode=live  ("LIVE_SERVICE_PROOF")     — zero page.route mocks; probes real gateway
 *                endpoints (/api/v1/subscriptions, /api/v1/contracts/7/amendments) and fails
 *                closed (non-zero exit) on 502/503/504/401/403/500/network error/empty fallback.
 *
 * Usage:
 *   node frontend/e2e/uat-drg-537-amendments.mjs --mode=mock --port=4218
 *   node frontend/e2e/uat-drg-537-amendments.mjs --mode=live --port=4218
 *   node frontend/e2e/uat-drg-537-amendments.mjs --mode=mock --base-url=http://127.0.0.1:4218
 *   node frontend/e2e/uat-drg-537-amendments.mjs --help
 */
import { pathToFileURL } from 'node:url';
import { launch, BASE } from './lib/browser.mjs';

const PROOF_MODES = {
  mock: 'MOCKED_TRANSPORT_PROOF',
  live: 'LIVE_SERVICE_PROOF',
};

const ACTION_TIMEOUT_MS = Number(process.env.UAT_DRG537_TIMEOUT_MS) || 15000;

function printHelp() {
  console.log(`DRG-537 Amend-First Contract Amendments Playwright Acceptance Harness

Usage:
  node frontend/e2e/uat-drg-537-amendments.mjs [options]

Options:
  --mode=mock|live      Execution mode (default: mock)
                        mock -> MOCKED_TRANSPORT_PROOF (Playwright page.route mocks,
                                seeds XSRF-TOKEN cookie, runs A1..A5)
                        live -> LIVE_SERVICE_PROOF (zero mocks; probes
                                /api/v1/subscriptions?page=0&size=1 and
                                /api/v1/contracts/7/amendments; fails closed on
                                502/503/504/401/403/500/network error/empty fallback)
  --base-url=<url>      Target Angular app URL (default: UAT_BASE_URL or ${BASE})
  --port=<n>            Shorthand for http://127.0.0.1:<n> when --base-url is omitted
  -h, --help            Print this help message and exit 0

Mock-Mode Journeys (DRG-537 / DEC-018):
  A1  Contract Detail (/contracts/7) -> click open-contract-amendments -> /contracts/7/amendments
      renders DataTableComponent with rows + start-amendment-btn
  A2  Empty state ("No amendment documents", 0 invented rows) + HTTP 503 alert banner
      ([data-testid="amendment-list-error"][role="alert"]) + Retry recovery
  A3  Start Amendment (/contracts/7/amendments/new): readonly intent="AMEND", notice mentions
      "Opportunities", signature-policy-select defaults to CLICK_THROUGH with ONLY CLICK_THROUGH
      and NOT_REQUIRED (zero WET/E_SIGN), multi-line UPDATE + ADD submit with Idempotency-Key
  A4  Amendment Detail workflow: first Submit returns 409 LEGAL_REVIEW_REQUIRED (stays DRAFT,
      alert banner visible), second Submit -> IN_REVIEW -> Record approval -> APPROVED ->
      Accept -> ACCEPTED -> Execute -> EXECUTED (terminal; withdraw-amendment-btn absent),
      verifying fresh Idempotency-Key & current version on every mutation
  A5  Withdraw flow on an open amendment -> WITHDRAWN (terminal; withdraw-amendment-btn absent)
`);
}

export function parseCliArgs(argv) {
  let mode = 'mock';
  let baseUrl = null;
  let port = null;
  let help = false;

  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    if (arg === '--help' || arg === '-h') {
      help = true;
      continue;
    }
    if (arg.startsWith('--mode=')) {
      mode = arg.slice('--mode='.length).trim();
      continue;
    }
    if (arg === '--mode' && i + 1 < argv.length) {
      mode = String(argv[++i]).trim();
      continue;
    }
    if (arg.startsWith('--base-url=')) {
      baseUrl = arg.slice('--base-url='.length).trim();
      continue;
    }
    if (arg === '--base-url' && i + 1 < argv.length) {
      baseUrl = String(argv[++i]).trim();
      continue;
    }
    if (arg.startsWith('--port=')) {
      port = arg.slice('--port='.length).trim();
      continue;
    }
    if (arg === '--port' && i + 1 < argv.length) {
      port = String(argv[++i]).trim();
      continue;
    }
    throw new Error(`Unknown CLI argument: ${arg} (use --help for usage)`);
  }

  if (mode !== 'mock' && mode !== 'live') {
    throw new Error(`Invalid --mode="${mode}". Expected "mock" or "live".`);
  }

  let resolvedBaseUrl;
  if (baseUrl) {
    resolvedBaseUrl = baseUrl.replace(/\/+$/, '');
  } else if (port !== null) {
    const numericPort = Number(port);
    if (!Number.isInteger(numericPort) || numericPort < 1 || numericPort > 65535) {
      throw new Error(`Invalid --port="${port}". Expected an integer between 1 and 65535.`);
    }
    resolvedBaseUrl = `http://127.0.0.1:${numericPort}`;
  } else {
    resolvedBaseUrl = BASE.replace(/\/+$/, '');
  }

  return {
    mode,
    proofMode: PROOF_MODES[mode],
    baseUrl: resolvedBaseUrl,
    help,
  };
}

function assertCondition(condition, message) {
  if (!condition) {
    throw new Error(message);
  }
}

function cloneJson(value) {
  return JSON.parse(JSON.stringify(value));
}

function toSummary(doc) {
  return {
    id: doc.id,
    contractId: doc.contractId,
    provisionalNumber: doc.provisionalNumber,
    amendmentSeq: doc.amendmentSeq,
    amendmentNumber: doc.amendmentNumber,
    documentKind: doc.documentKind || 'AMENDMENT',
    status: doc.status,
    signaturePolicy: doc.signaturePolicy || 'CLICK_THROUGH',
    actionDate: doc.actionDate || '2026-06-01',
    contractEffectiveDate: doc.contractEffectiveDate || '2026-06-01',
    version: doc.version,
    currency: doc.currency || 'USD',
    tcvDelta: doc.tcvDelta,
    arrDelta: doc.arrDelta,
  };
}

async function installMockGateway(page, baseUrl) {
  await page.context().addCookies([
    { name: 'XSRF-TOKEN', value: 'mock-csrf-token', url: baseUrl },
  ]);

  const subscription7 = {
    id: 7,
    uuid: '11111111-1111-4111-8111-111111111111',
    subscriptionNumber: 'SUB-2026-0007',
    customerId: 'ACME-CORP',
    quoteId: 'Q-2026-0101',
    planName: 'Enterprise Platform Annual',
    status: 'ACTIVE',
    startDate: '2026-01-01',
    endDate: '2026-12-31',
    renewalDate: '2026-12-31',
    mrr: 4000,
    arr: 48000,
    currencyCode: 'USD',
    erpSyncStatus: 'SYNCED',
  };

  const seededAmendments = new Map([
    [
      'amd-seeded-001',
      {
        id: 'amd-seeded-001',
        contractId: '7',
        provisionalNumber: 'SUB-2026-0007-P001',
        amendmentSeq: 1,
        amendmentNumber: 'SUB-2026-0007-A001',
        documentKind: 'AMENDMENT',
        status: 'EXECUTED',
        version: 4,
        contentDigest: 'a'.repeat(64),
        approvalRef: 'APR-2026-001',
        signatureEnvelopeRef: null,
        tcvDelta: '12000.00',
        arrDelta: '12000.00',
        oneTimeTotal: '0.00',
        creditTotal: '0.00',
        signaturePolicy: 'CLICK_THROUGH',
        actionDate: '2026-03-01',
        contractEffectiveDate: '2026-03-01',
        currency: 'USD',
        intent: 'AMEND',
        revisions: [
          {
            revisionNo: 1,
            lifecycleChangeRevision: 1,
            statusAtClose: 'EXECUTED',
            contentDigest: 'a'.repeat(64),
            inputsSnapshotRef: 'cam-envelope:v1:seeded',
            targetQuoteId: '33333333-3333-4333-8333-333333333333',
          },
        ],
        lines: [
          {
            changeLineRef: 'line-seeded-1',
            revisionNo: 1,
            productExternalId: 'ENT-SEAT-01',
            pricebookVersion: 'pb-2026-v1',
            configurationHash: 'b'.repeat(64),
            policyDecisionId: 'dec-001',
            businessCategory: 'UPSELL',
            sourceAcceptedLineUuid: '22222222-2222-4222-8222-222222222222',
            action: 'UPDATE',
            startQty: '50',
            deltaQty: '10',
            endQty: '60',
            effectiveFrom: '2026-03-01',
            effectiveTo: '2026-12-31',
          },
        ],
      },
    ],
    [
      'amd-open-withdraw',
      {
        id: 'amd-open-withdraw',
        contractId: '7',
        provisionalNumber: 'SUB-2026-0007-P099',
        amendmentSeq: null,
        amendmentNumber: null,
        documentKind: 'AMENDMENT',
        status: 'IN_REVIEW',
        version: 2,
        contentDigest: 'c'.repeat(64),
        approvalRef: null,
        signatureEnvelopeRef: null,
        tcvDelta: '2400.00',
        arrDelta: '2400.00',
        oneTimeTotal: '0.00',
        creditTotal: '0.00',
        signaturePolicy: 'CLICK_THROUGH',
        actionDate: '2026-05-01',
        contractEffectiveDate: '2026-05-01',
        currency: 'USD',
        intent: 'AMEND',
        revisions: [
          {
            revisionNo: 1,
            lifecycleChangeRevision: 1,
            statusAtClose: 'OPEN',
            contentDigest: 'c'.repeat(64),
            inputsSnapshotRef: 'cam-envelope:v1:withdraw-test',
            targetQuoteId: '44444444-4444-4444-8444-444444444444',
          },
        ],
        lines: [
          {
            changeLineRef: 'line-withdraw-1',
            revisionNo: 1,
            productExternalId: 'ENT-SEAT-01',
            pricebookVersion: 'pb-2026-v1',
            configurationHash: 'd'.repeat(64),
            policyDecisionId: 'dec-099',
            businessCategory: 'UPSELL',
            sourceAcceptedLineUuid: '22222222-2222-4222-8222-222222222222',
            action: 'UPDATE',
            startQty: '60',
            deltaQty: '2',
            endQty: '62',
            effectiveFrom: '2026-05-01',
            effectiveTo: '2026-12-31',
          },
        ],
      },
    ],
  ]);

  let nextCreatedSeq = 2;

  const state = {
    listMode: 'normal', // 'normal' | 'empty' | 'fail503Once'
    failNextSubmitWith409LegalReview: false,
    ledger: {
      createCalls: [],
      submitCalls: [],
      approvalCalls: [],
      acceptCalls: [],
      executeCalls: [],
      withdrawCalls: [],
    },
  };

  await page.route('**/api/v1/**', async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    const pathname = url.pathname;
    const method = req.method().toUpperCase();
    const idempotencyKey = req.headers()['idempotency-key'] || '';

    const json = (body, status = 200) =>
      route.fulfill({
        status,
        contentType: 'application/json',
        body: JSON.stringify(body),
      });

    if (pathname === '/api/v1/csrf' && method === 'GET') {
      return route.fulfill({
        status: 200,
        headers: {
          'Set-Cookie': 'XSRF-TOKEN=mock-csrf-token; Path=/',
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({ token: 'mock-csrf-token' }),
      });
    }

    if (pathname === '/api/v1/subscriptions/7' && method === 'GET') {
      return json(cloneJson(subscription7));
    }

    if (pathname === '/api/v1/assets' && method === 'GET') {
      return json([
        {
          id: 901,
          productRef: 'ENT-SEAT-01',
          quantity: 50,
          status: 'ACTIVE',
          effectiveStart: '2026-01-01',
          effectiveEnd: '2026-12-31',
        },
      ]);
    }

    const listOrCreateMatch = pathname.match(/^\/api\/v1\/contracts\/([^/]+)\/amendments$/);
    if (listOrCreateMatch && method === 'GET') {
      const contractId = decodeURIComponent(listOrCreateMatch[1]);
      if (state.listMode === 'fail503Once') {
        state.listMode = 'normal';
        return json(
          {
            success: false,
            errorCode: 'SERVICE_UNAVAILABLE',
            message: 'Contract amendment service is temporarily unavailable (503).',
          },
          503
        );
      }
      if (state.listMode === 'empty') {
        return json({
          success: true,
          data: { content: [], number: 0, size: 20, totalElements: 0, totalPages: 0 },
        });
      }
      const rows = Array.from(seededAmendments.values())
        .filter((d) => String(d.contractId) === String(contractId))
        .map(toSummary);
      return json({
        success: true,
        data: {
          content: rows,
          number: 0,
          size: 20,
          totalElements: rows.length,
          totalPages: rows.length > 0 ? 1 : 0,
        },
      });
    }

    if (listOrCreateMatch && method === 'POST') {
      const contractId = decodeURIComponent(listOrCreateMatch[1]);
      const payload = req.postDataJSON() || {};
      state.ledger.createCalls.push({ contractId, idempotencyKey, payload });
      const createdId = `amd-created-${String(nextCreatedSeq).padStart(3, '0')}`;
      const provNum = `SUB-2026-0007-P${String(nextCreatedSeq).padStart(3, '0')}`;
      nextCreatedSeq += 1;

      const created = {
        id: createdId,
        contractId,
        provisionalNumber: provNum,
        amendmentSeq: null,
        amendmentNumber: null,
        documentKind: 'AMENDMENT',
        status: 'DRAFT',
        version: 1,
        contentDigest: null,
        approvalRef: null,
        signatureEnvelopeRef: null,
        tcvDelta: '6000.00',
        arrDelta: '6000.00',
        oneTimeTotal: '0.00',
        creditTotal: '0.00',
        signaturePolicy: payload.signaturePolicy || 'CLICK_THROUGH',
        actionDate: payload.actionDate || '2026-06-01',
        contractEffectiveDate: payload.contractEffectiveDate || '2026-06-01',
        currency: payload.currency || 'USD',
        intent: payload.intent || 'AMEND',
        revisions: [
          {
            revisionNo: 1,
            lifecycleChangeRevision: payload.lifecycleChangeRevision || 1,
            statusAtClose: 'OPEN',
            contentDigest: null,
            inputsSnapshotRef: payload.inputsSnapshotRef || 'ui-amendment-draft',
            targetQuoteId: payload.targetQuoteId || null,
          },
        ],
        lines: (payload.lines || []).map((line, i) => ({
          changeLineRef: line.changeLineRef || `created-line-${i + 1}`,
          revisionNo: 1,
          productExternalId: i === 0 ? 'ENT-SEAT-01' : 'SUP-PREM-01',
          pricebookVersion: 'pb-2026-v1',
          configurationHash: 'e'.repeat(64),
          policyDecisionId: `dec-new-${i + 1}`,
          businessCategory: line.category || 'UPSELL',
          sourceAcceptedLineUuid: line.sourceAcceptedLineUuid || null,
          action: line.action,
          startQty: line.startQty,
          deltaQty: line.deltaQty,
          endQty: line.endQty,
          effectiveFrom: line.effectiveFrom,
          effectiveTo: line.effectiveTo,
        })),
      };
      seededAmendments.set(createdId, created);
      return json({ success: true, data: cloneJson(created) }, 201);
    }

    const transitionMatch = pathname.match(
      /^\/api\/v1\/amendments\/([^/:]+):(submit|record-approval|accept|send-for-signature|execute|withdraw)$/
    );
    if (transitionMatch && method === 'POST') {
      const amendmentId = decodeURIComponent(transitionMatch[1]);
      const action = transitionMatch[2];
      const payload = req.postDataJSON() || {};
      const doc = seededAmendments.get(amendmentId);
      if (!doc) {
        return json({ success: false, errorCode: 'RESOURCE_NOT_FOUND', message: 'Amendment not found' }, 404);
      }

      if (action === 'submit') {
        state.ledger.submitCalls.push({ amendmentId, idempotencyKey, version: payload.version });
        if (state.failNextSubmitWith409LegalReview) {
          state.failNextSubmitWith409LegalReview = false;
          return json(
            {
              success: false,
              errorCode: 'LEGAL_REVIEW_REQUIRED',
              message: 'Legal review is required before this amendment can be submitted.',
            },
            409
          );
        }
        doc.status = 'IN_REVIEW';
        doc.version += 1;
        doc.contentDigest = 'f'.repeat(64);
        return json({ success: true, data: cloneJson(doc) });
      }

      if (action === 'record-approval') {
        state.ledger.approvalCalls.push({
          amendmentId,
          idempotencyKey,
          version: payload.version,
          approvalRef: payload.approvalRef,
        });
        doc.status = 'APPROVED';
        doc.approvalRef = payload.approvalRef;
        doc.version += 1;
        return json({ success: true, data: cloneJson(doc) });
      }

      if (action === 'accept') {
        state.ledger.acceptCalls.push({ amendmentId, idempotencyKey, version: payload.version });
        doc.status = 'ACCEPTED';
        doc.version += 1;
        return json({ success: true, data: cloneJson(doc) });
      }

      if (action === 'execute') {
        state.ledger.executeCalls.push({ amendmentId, idempotencyKey, version: payload.version });
        doc.status = 'EXECUTED';
        doc.amendmentSeq = 2;
        doc.amendmentNumber = 'SUB-2026-0007-A002';
        doc.version += 1;
        return json({ success: true, data: cloneJson(doc) });
      }

      if (action === 'withdraw') {
        state.ledger.withdrawCalls.push({ amendmentId, idempotencyKey, version: payload.version });
        doc.status = 'WITHDRAWN';
        doc.version += 1;
        return json({ success: true, data: cloneJson(doc) });
      }
    }

    const getAmendmentMatch = pathname.match(/^\/api\/v1\/amendments\/([^/:]+)$/);
    if (getAmendmentMatch && method === 'GET') {
      const amendmentId = decodeURIComponent(getAmendmentMatch[1]);
      const doc = seededAmendments.get(amendmentId);
      if (!doc) {
        return json({ success: false, errorCode: 'RESOURCE_NOT_FOUND', message: 'Amendment not found' }, 404);
      }
      return json({ success: true, data: cloneJson(doc) });
    }

    return json({ success: true, data: [] });
  });

  return state;
}

async function runMockJourneys(baseUrl) {
  const { browser, page } = await launch({ timeoutMs: ACTION_TIMEOUT_MS });
  const browserVersion = browser.version();
  const pageErrors = [];
  const consoleErrors = [];
  let allow503ConsoleError = false;
  let allow409ConsoleError = false;

  page.on('pageerror', (err) => pageErrors.push(err.message));
  page.on('console', (msg) => {
    if (msg.type() === 'error') {
      const text = msg.text();
      if (allow503ConsoleError && (text.includes('503') || text.includes('Service Unavailable'))) {
        return;
      }
      if (allow409ConsoleError && (text.includes('409') || text.includes('Conflict'))) {
        return;
      }
      consoleErrors.push(text);
    }
  });

  const mockState = await installMockGateway(page, baseUrl);
  const journeys = [];
  let createdAmendmentId = null;

  async function runJourney(id, name, fn) {
    const started = Date.now();
    try {
      const details = await fn();
      journeys.push({ id, name, status: 'PASS', durationMs: Date.now() - started, details });
    } catch (err) {
      journeys.push({
        id,
        name,
        status: 'FAIL',
        durationMs: Date.now() - started,
        error: err instanceof Error ? err.message : String(err),
      });
    }
  }

  try {
    // A1: Contract Detail -> Amendments List
    await runJourney('A1', 'Contract Detail -> Amendments List (/contracts/7 -> /contracts/7/amendments)', async () => {
      await page.goto(`${baseUrl}/contracts/7`, { waitUntil: 'domcontentloaded' });
      const openBtn = page.locator('[data-testid="open-contract-amendments"]');
      await openBtn.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await openBtn.click();

      await page.waitForURL(/\/contracts\/7\/amendments$/, { timeout: ACTION_TIMEOUT_MS });
      const table = page.locator('[data-testid="data-table"]');
      await table.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await table.getByText('SUB-2026-0007-P001').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      const startBtn = page.locator('[data-testid="start-amendment-btn"]');
      await startBtn.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      return { url: page.url(), seededRowVisible: true, startButtonVisible: true };
    });

    // A2: Empty State & HTTP 503 Alert + Retry Recovery
    await runJourney('A2', 'Empty State ("No amendment documents") & HTTP 503 Alert + Retry Recovery', async () => {
      mockState.listMode = 'empty';
      await page.goto(`${baseUrl}/contracts/7/amendments`, { waitUntil: 'domcontentloaded' });
      await page.getByText('No amendment documents').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const emptyTableCount = await page.locator('[data-testid="data-table"]').count();
      assertCondition(emptyTableCount === 0, `Expected 0 tables in empty state, got ${emptyTableCount}`);

      mockState.listMode = 'fail503Once';
      allow503ConsoleError = true;
      await page.goto(`${baseUrl}/contracts/7/amendments`, { waitUntil: 'domcontentloaded' });
      const errBanner = page.locator('[data-testid="amendment-list-error"][role="alert"]');
      await errBanner.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const errText = ((await errBanner.textContent()) || '').trim();
      assertCondition(
        errText.includes('SERVICE_UNAVAILABLE') || errText.includes('503') || errText.includes('unavailable'),
        `Unexpected 503 alert copy: ${errText}`
      );
      allow503ConsoleError = false;

      await errBanner.getByRole('button', { name: /Retry/i }).click();
      await page.locator('[data-testid="data-table"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await errBanner.waitFor({ state: 'hidden', timeout: ACTION_TIMEOUT_MS });
      return { emptyStateVerified: true, errorBannerText: errText, retryRecovered: true };
    });

    // A3: Start Amendment (AMEND / CLICK_THROUGH / No WET or E_SIGN / Multi-Line UPDATE + ADD)
    await runJourney('A3', 'Start Amendment (AMEND, CLICK_THROUGH, No WET/E_SIGN, Multi-Line UPDATE + ADD)', async () => {
      await page.locator('[data-testid="start-amendment-btn"]').click();
      await page.waitForURL(/\/contracts\/7\/amendments\/new$/, { timeout: ACTION_TIMEOUT_MS });

      const intentInput = page.locator('[data-testid="amendment-intent-input"]');
      await intentInput.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const intentVal = await intentInput.inputValue();
      const intentReadOnly = await intentInput.evaluate((el) => el.readOnly);
      assertCondition(intentVal === 'AMEND', `Expected intent="AMEND", got "${intentVal}"`);
      assertCondition(intentReadOnly === true, 'Expected amendment-intent-input to be readonly');

      const noticeText = ((await page.locator('[data-testid="amend-first-notice"]').textContent()) || '').trim();
      assertCondition(noticeText.includes('Opportunities'), `Expected amend-first-notice to mention "Opportunities", got: ${noticeText}`);

      const policySelect = page.locator('[data-testid="signature-policy-select"]');
      const initialPolicyText = ((await policySelect.textContent()) || '').trim();
      assertCondition(
        initialPolicyText.includes('Click-through'),
        `Expected signature-policy-select default CLICK_THROUGH, got "${initialPolicyText}"`
      );
      await policySelect.click();
      const optionLocator = page.locator('mat-option');
      await optionLocator.first().waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const optionTexts = (await optionLocator.allTextContents()).map((t) => t.trim());
      assertCondition(
        optionTexts.length === 2 &&
          optionTexts.some((t) => /Click-through/i.test(t)) &&
          optionTexts.some((t) => /No signature required/i.test(t)),
        `Expected strictly CLICK_THROUGH & NOT_REQUIRED options, got ${JSON.stringify(optionTexts)}`
      );
      assertCondition(
        !optionTexts.some((t) => /WET|E_SIGN|Wet|E-sign/i.test(t)),
        `Forbidden WET/E_SIGN option found: ${JSON.stringify(optionTexts)}`
      );
      await page.getByRole('option', { name: /Click-through/i }).click();

      // Fill Line 0 (UPDATE)
      await page.locator('[data-testid="line-subscription-0"]').fill('11111111-1111-4111-8111-111111111111');
      await page.locator('[data-testid="line-source-uuid-0"]').fill('22222222-2222-4222-8222-222222222222');
      await page.locator('[data-testid="line-start-qty-0"]').fill('10');
      await page.locator('[data-testid="line-delta-qty-0"]').fill('5');
      await page.locator('[data-testid="line-end-qty-0"]').fill('15');

      // Add Line 1 (ADD)
      await page.locator('[data-testid="add-amendment-line-btn"]').click();
      await page.locator('[data-testid="remove-amendment-line-1"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const line1Action = ((await page.locator('[data-testid="line-action-1"]').textContent()) || '').trim();
      assertCondition(line1Action.includes('ADD'), `Expected line-action-1 to default to ADD, got "${line1Action}"`);

      await page.locator('[data-testid="line-subscription-1"]').fill('11111111-1111-4111-8111-111111111111');
      await page.locator('[data-testid="line-start-qty-1"]').fill('0');
      await page.locator('[data-testid="line-delta-qty-1"]').fill('2');
      await page.locator('[data-testid="line-end-qty-1"]').fill('2');

      await page.locator('[data-testid="create-amendment-submit"]').click();
      await page.waitForURL(/\/contracts\/7\/amendments\/amd-created-\d+$/, { timeout: ACTION_TIMEOUT_MS });

      assertCondition(mockState.ledger.createCalls.length === 1, `Expected 1 POST create call, got ${mockState.ledger.createCalls.length}`);
      const call = mockState.ledger.createCalls[0];
      assertCondition(call.idempotencyKey.length > 0, 'Expected non-empty Idempotency-Key header on create');
      assertCondition(call.payload.intent === 'AMEND', `Expected payload.intent="AMEND", got "${call.payload.intent}"`);
      assertCondition(call.payload.signaturePolicy === 'CLICK_THROUGH', `Expected CLICK_THROUGH, got "${call.payload.signaturePolicy}"`);
      assertCondition(
        Array.isArray(call.payload.lines) &&
          call.payload.lines.length === 2 &&
          call.payload.lines[0].action === 'UPDATE' &&
          call.payload.lines[1].action === 'ADD',
        `Expected 2 lines [UPDATE, ADD], got ${JSON.stringify(call.payload.lines)}`
      );

      createdAmendmentId = page.url().split('/').pop();
      return {
        createdAmendmentId,
        idempotencyKey: call.idempotencyKey,
        signatureOptions: optionTexts,
        lineActions: call.payload.lines.map((l) => l.action),
      };
    });

    // A4: Detail Workflow + 409 LEGAL_REVIEW_REQUIRED -> Submit -> Record Approval -> Accept -> Execute
    await runJourney('A4', 'Detail Workflow (409 LEGAL_REVIEW_REQUIRED -> Submit -> Approve -> Accept -> Execute)', async () => {
      assertCondition(createdAmendmentId !== null, 'A3 must create an amendment before A4 runs');
      const submitBtn = page.locator('[data-testid="submit-amendment-btn"]');
      await submitBtn.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await page.locator('[data-testid="data-table"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      // 1. First Submit fails closed with 409 LEGAL_REVIEW_REQUIRED (no optimistic mutation)
      mockState.failNextSubmitWith409LegalReview = true;
      allow409ConsoleError = true;
      await submitBtn.click();
      const actionErr = page.locator('[data-testid="amendment-action-error"][role="alert"]');
      await actionErr.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const errText = ((await actionErr.textContent()) || '').trim();
      assertCondition(errText.includes('LEGAL_REVIEW_REQUIRED'), `Expected LEGAL_REVIEW_REQUIRED banner, got: ${errText}`);
      allow409ConsoleError = false;
      assertCondition(await submitBtn.isVisible(), 'Expected submit-amendment-btn to remain visible (DRAFT unchanged)');

      // 2. Second Submit succeeds -> IN_REVIEW
      await submitBtn.click();
      await page.locator('[data-testid="approval-panel"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await actionErr.waitFor({ state: 'hidden', timeout: ACTION_TIMEOUT_MS });

      // 3. Record approval -> APPROVED
      await page.locator('[data-testid="approval-ref-input"]').fill('APR-2026-537');
      await page.locator('[data-testid="record-approval-btn"]').click();
      const acceptBtn = page.locator('[data-testid="accept-amendment-btn"]');
      await acceptBtn.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await page.locator('[data-testid="send-signature-btn"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      // 4. Accept -> ACCEPTED
      await acceptBtn.click();
      const executeBtn = page.locator('[data-testid="execute-amendment-btn"]');
      await executeBtn.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      // 5. Execute -> EXECUTED (terminal)
      await executeBtn.click();
      await page.getByText('SUB-2026-0007-A002').first().waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await page.locator('[data-testid="withdraw-amendment-btn"]').waitFor({ state: 'hidden', timeout: ACTION_TIMEOUT_MS });
      assertCondition(
        (await page.locator('[data-testid="withdraw-amendment-btn"]').count()) === 0,
        'Expected withdraw-amendment-btn to be absent on terminal EXECUTED document'
      );

      // Verify every mutation sent a unique non-empty Idempotency-Key & exact expected version
      const allKeys = [
        ...mockState.ledger.submitCalls.map((c) => c.idempotencyKey),
        ...mockState.ledger.approvalCalls.map((c) => c.idempotencyKey),
        ...mockState.ledger.acceptCalls.map((c) => c.idempotencyKey),
        ...mockState.ledger.executeCalls.map((c) => c.idempotencyKey),
      ];
      assertCondition(allKeys.length === 5, `Expected 5 transition calls (2 submit + approve + accept + execute), got ${allKeys.length}`);
      assertCondition(allKeys.every((k) => k.length > 0), 'Every transition must send a non-empty Idempotency-Key');
      assertCondition(new Set(allKeys).size === 5, `Expected 5 unique Idempotency-Keys, got ${new Set(allKeys).size}`);

      assertCondition(
        mockState.ledger.submitCalls[0].version === 1 &&
          mockState.ledger.submitCalls[1].version === 1 &&
          mockState.ledger.approvalCalls[0].version === 2 &&
          mockState.ledger.acceptCalls[0].version === 3 &&
          mockState.ledger.executeCalls[0].version === 4,
        `Unexpected version progression: ${JSON.stringify({
          submit: mockState.ledger.submitCalls.map((c) => c.version),
          approve: mockState.ledger.approvalCalls.map((c) => c.version),
          accept: mockState.ledger.acceptCalls.map((c) => c.version),
          execute: mockState.ledger.executeCalls.map((c) => c.version),
        })}`
      );

      return {
        legalReview409Verified: true,
        finalStatus: 'EXECUTED',
        finalNumber: 'SUB-2026-0007-A002',
        uniqueIdempotencyKeys: new Set(allKeys).size,
        versions: [1, 1, 2, 3, 4],
      };
    });

    // A5: Withdraw Flow
    await runJourney('A5', 'Withdraw Open Amendment -> WITHDRAWN (Terminal)', async () => {
      await page.goto(`${baseUrl}/contracts/7/amendments/amd-open-withdraw`, { waitUntil: 'domcontentloaded' });
      const withdrawBtn = page.locator('[data-testid="withdraw-amendment-btn"]');
      await withdrawBtn.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await withdrawBtn.click();

      await withdrawBtn.waitFor({ state: 'hidden', timeout: ACTION_TIMEOUT_MS });
      assertCondition(
        (await page.locator('[data-testid="withdraw-amendment-btn"]').count()) === 0,
        'Expected withdraw-amendment-btn absent on terminal WITHDRAWN document'
      );
      await page.getByText(/withdrawn/i).first().waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      assertCondition(mockState.ledger.withdrawCalls.length === 1, 'Expected 1 withdraw call');
      assertCondition(mockState.ledger.withdrawCalls[0].idempotencyKey.length > 0, 'Expected non-empty Idempotency-Key on withdraw');
      assertCondition(mockState.ledger.withdrawCalls[0].version === 2, `Expected version 2, got ${mockState.ledger.withdrawCalls[0].version}`);

      return {
        finalStatus: 'WITHDRAWN',
        idempotencyKey: mockState.ledger.withdrawCalls[0].idempotencyKey,
        version: mockState.ledger.withdrawCalls[0].version,
      };
    });
  } finally {
    await browser.close();
  }

  const passed = journeys.filter((j) => j.status === 'PASS').length;
  const failed = journeys.filter((j) => j.status === 'FAIL').length;
  const ok = failed === 0 && pageErrors.length === 0 && consoleErrors.length === 0;

  return {
    ok,
    summary: {
      proofMode: PROOF_MODES.mock,
      baseUrl,
      browserVersion,
      passed,
      failed,
      total: journeys.length,
      pageErrors,
      consoleErrors,
      journeys,
    },
  };
}

async function runLiveProbe(baseUrl) {
  const { browser, page } = await launch({ timeoutMs: ACTION_TIMEOUT_MS });
  const browserVersion = browser.version();
  const endpoints = [
    '/api/v1/subscriptions?page=0&size=1',
    '/api/v1/contracts/7/amendments',
  ];

  // ZERO page.route mocks installed in --mode=live!
  const probes = [];
  let appReachable = false;
  let appLoadError = null;

  try {
    try {
      const resp = await page.goto(baseUrl, { waitUntil: 'domcontentloaded', timeout: ACTION_TIMEOUT_MS });
      appReachable = Boolean(resp && resp.status() >= 200 && resp.status() < 400);
    } catch (err) {
      appLoadError = err instanceof Error ? err.message : String(err);
    }

    for (const path of endpoints) {
      const targetUrl = `${baseUrl}${path}`;
      try {
        const result = await page.evaluate(async (url) => {
          try {
            const res = await fetch(url, { headers: { Accept: 'application/json' } });
            const text = await res.text();
            let parsed = null;
            try {
              parsed = JSON.parse(text);
            } catch {
              parsed = null;
            }
            return { ok: res.ok, status: res.status, parsed, bodyPreview: text.slice(0, 160), networkError: null };
          } catch (err) {
            return { ok: false, status: 0, parsed: null, bodyPreview: '', networkError: String(err) };
          }
        }, targetUrl);

        const isNonEmptyValidPayload =
          result.ok &&
          result.status === 200 &&
          result.parsed !== null &&
          typeof result.parsed === 'object' &&
          !('errorCode' in result.parsed && result.parsed.success === false);

        const failClosedReason = result.networkError
          ? `NETWORK_ERROR: ${result.networkError}`
          : [502, 503, 504].includes(result.status)
            ? `UPSTREAM_UNAVAILABLE_HTTP_${result.status}`
            : [401, 403].includes(result.status)
              ? `AUTH_REQUIRED_HTTP_${result.status}`
              : result.status >= 500
                ? `SERVER_ERROR_HTTP_${result.status}`
                : !isNonEmptyValidPayload
                  ? `INVALID_OR_UNHEALTHY_HTTP_${result.status}`
                  : null;

        probes.push({
          path,
          status: result.status,
          liveReady: failClosedReason === null,
          failClosedReason,
          bodyPreview: result.bodyPreview,
        });
      } catch (err) {
        probes.push({
          path,
          status: 0,
          liveReady: false,
          failClosedReason: `PROBE_EXCEPTION: ${err instanceof Error ? err.message : String(err)}`,
          bodyPreview: '',
        });
      }
    }
  } finally {
    await browser.close();
  }

  const allLiveReady = appReachable && probes.every((p) => p.liveReady);
  return {
    ok: allLiveReady,
    summary: {
      proofMode: PROOF_MODES.live,
      verdict: allLiveReady ? 'LIVE_SERVICE_PROOF: PASS' : 'LIVE_SERVICE_PROOF: BLOCKED/FAIL',
      baseUrl,
      browserVersion,
      appReachable,
      appLoadError,
      liveStackAvailable: allLiveReady,
      mocksInstalled: 0,
      probes,
    },
  };
}

async function main() {
  const opts = parseCliArgs(process.argv.slice(2));
  if (opts.help) {
    printHelp();
    process.exit(0);
  }

  const outcome =
    opts.mode === 'mock' ? await runMockJourneys(opts.baseUrl) : await runLiveProbe(opts.baseUrl);

  console.log(JSON.stringify(outcome.summary, null, 2));
  process.exit(outcome.ok ? 0 : 1);
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  main().catch((err) => {
    console.error(err instanceof Error ? err.stack || err.message : String(err));
    process.exit(1);
  });
}
