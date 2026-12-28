#!/usr/bin/env node
/**
 * DRG-537 ([UI-CPQ] Amend-First Contract Amendments UI) Real Chromium Playwright Acceptance Harness.
 *
 * Strictly separates:
 *   --mode=mock  ("MOCKED_TRANSPORT_PROOF") — deterministic Playwright page.route interception
 *                against an isolated local Angular dev server (never hits real backend services).
 *   --mode=live  ("LIVE_SERVICE_PROOF")     — zero page.route mocks; probes real gateway
 *                endpoints (/api/v1/subscriptions, /api/v1/subscriptions/{id},
 *                /api/v1/contracts/{contractHeaderUuid}/amendments) using ids read from the live
 *                responses only, and fails closed (non-zero exit) on
 *                502/503/504/401/403/500/network error/empty fallback/no linked contract header.
 *
 * Two different ids: subscription routes take the numeric subscription id; amendment routes take
 * the CAM contract header UUID (SubscriptionDto.contractId).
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

// Same shape check as contract-detail.component.ts.
const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

// Mock-mode fixtures only. --mode=live must never read these.
// Three distinct ids, so that using one where another belongs fails a journey.
const MOCK_SUBSCRIPTION_ID = 7;
const MOCK_SUBSCRIPTION_UUID = '11111111-1111-4111-8111-111111111111';
const MOCK_CONTRACT_HEADER_UUID = 'c7a11ead-0000-4000-8000-000000000007';

function printHelp() {
  console.log(`DRG-537 Amend-First Contract Amendments Playwright Acceptance Harness

Usage:
  node frontend/e2e/uat-drg-537-amendments.mjs [options]

Options:
  --mode=mock|live      Execution mode (default: mock)
                        mock -> MOCKED_TRANSPORT_PROOF (Playwright page.route mocks,
                                seeds XSRF-TOKEN cookie, runs A1..A6)
                        live -> LIVE_SERVICE_PROOF (zero mocks; probes the subscription list,
                                one linked subscription and its contract header's amendments;
                                fails closed on 502/503/504/401/403/500/network error/
                                empty fallback/no linked contract header)
  --base-url=<url>      Target Angular app URL (default: UAT_BASE_URL or ${BASE})
  --port=<n>            Shorthand for http://127.0.0.1:<n> when --base-url is omitted
  -h, --help            Print this help message and exit 0

Mock-Mode Journeys (DRG-537 / DEC-018):
  A1  Contract Detail (/contracts/7) -> open-contract-amendments -> /contracts/{headerUuid}/amendments
      renders DataTableComponent with rows + start-amendment-btn
  A2  Empty state ("No amendment documents", 0 invented rows) + HTTP 503 alert banner
      ([data-testid="amendment-list-error"][role="alert"]) + Retry recovery
  A3  Start Amendment (/contracts/{headerUuid}/amendments/new): readonly intent="AMEND", notice mentions
      "Opportunities", signature-policy-select defaults to CLICK_THROUGH with ONLY CLICK_THROUGH
      and NOT_REQUIRED (zero WET/E_SIGN), multi-line UPDATE + ADD submit with Idempotency-Key
  A4  Amendment Detail workflow: first Submit returns 409 LEGAL_REVIEW_REQUIRED (stays DRAFT,
      alert banner visible), second Submit -> IN_REVIEW -> Record approval -> APPROVED ->
      Accept -> ACCEPTED -> Execute -> EXECUTED (terminal; withdraw-amendment-btn absent),
      verifying fresh Idempotency-Key & current version on every mutation
  A5  Withdraw flow on an open amendment -> WITHDRAWN (terminal; withdraw-amendment-btn absent)
  A6  Missing / non-UUID contract link: Amendments stays disabled, no amendment request is sent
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
    id: MOCK_SUBSCRIPTION_ID,
    uuid: MOCK_SUBSCRIPTION_UUID,
    contractId: MOCK_CONTRACT_HEADER_UUID,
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

  // Negative fixtures (A6). CAM serializes a null contractId by omitting the field.
  const { contractId: _linked, ...unlinked } = subscription7;
  const subscriptions = new Map([
    [String(MOCK_SUBSCRIPTION_ID), subscription7],
    ['8', { ...unlinked, id: 8, subscriptionNumber: 'SUB-2026-0008' }],
    ['9', { ...unlinked, id: 9, subscriptionNumber: 'SUB-2026-0009', contractId: '9' }],
  ]);

  const seededAmendments = new Map([
    [
      'amd-seeded-001',
      {
        id: 'amd-seeded-001',
        contractId: MOCK_CONTRACT_HEADER_UUID,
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
        contractId: MOCK_CONTRACT_HEADER_UUID,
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

  // Every API request the app makes, recorded independently of the route handlers.
  const requests = [];
  page.on('request', (req) => {
    const url = new URL(req.url());
    if (url.pathname.startsWith('/api/')) {
      requests.push({ method: req.method(), pathname: url.pathname, search: url.search });
    }
  });

  const state = {
    requests,
    rejected: [],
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

    // A wrong id must fail the run, not fall through to the generic success below.
    const reject = (status, errorCode) => {
      state.rejected.push({ method, pathname, search: url.search, status });
      return json({ success: false, errorCode, message: `Mock rejected ${method} ${pathname}` }, status);
    };

    if (pathname.startsWith('/api/v1/subscriptions/') && method === 'GET') {
      const sub = subscriptions.get(pathname.slice('/api/v1/subscriptions/'.length));
      // Real CAM wire shape: ApiResponse envelope, unwrapped by apiResponseInterceptor.
      return sub
        ? json({ success: true, data: cloneJson(sub), timestamp: '2026-06-01T00:00:00Z' })
        : reject(404, 'RESOURCE_NOT_FOUND');
    }

    if (pathname === '/api/v1/assets' && method === 'GET') {
      const subscriptionId = url.searchParams.get('subscriptionId');
      if (!subscriptions.has(subscriptionId)) {
        return reject(404, 'RESOURCE_NOT_FOUND');
      }
      if (subscriptionId !== String(MOCK_SUBSCRIPTION_ID)) {
        return json([]);
      }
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
    if (listOrCreateMatch) {
      const requested = decodeURIComponent(listOrCreateMatch[1]);
      // AmendmentController binds @PathVariable UUID contractId.
      if (!UUID_PATTERN.test(requested)) {
        return reject(400, 'VALIDATION_REJECTED');
      }
      if (requested !== MOCK_CONTRACT_HEADER_UUID) {
        return reject(404, 'RESOURCE_NOT_FOUND');
      }
    }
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
  const amendmentsPath = `/contracts/${MOCK_CONTRACT_HEADER_UUID}/amendments`;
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
    await runJourney('A1', 'Contract Detail -> Amendments List (/contracts/7 -> /contracts/{headerUuid}/amendments)', async () => {
      await page.goto(`${baseUrl}/contracts/7`, { waitUntil: 'domcontentloaded' });
      const openBtn = page.locator('[data-testid="open-contract-amendments"]');
      await openBtn.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await openBtn.click();

      await page.waitForURL((url) => url.pathname === `${amendmentsPath}`, { timeout: ACTION_TIMEOUT_MS });
      const table = page.locator('[data-testid="data-table"]');
      await table.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await table.getByText('SUB-2026-0007-P001').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      const startBtn = page.locator('[data-testid="start-amendment-btn"]');
      await startBtn.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const seen = mockState.requests.map((r) => `${r.method} ${r.pathname}${r.search}`);
      const subscriptionGet = `GET /api/v1/subscriptions/${MOCK_SUBSCRIPTION_ID}`;
      const assetsGet = `GET /api/v1/assets?subscriptionId=${MOCK_SUBSCRIPTION_ID}`;
      assertCondition(seen.includes(subscriptionGet), `Missing ${subscriptionGet}: ${JSON.stringify(seen)}`);
      assertCondition(seen.includes(assetsGet), `Missing ${assetsGet}: ${JSON.stringify(seen)}`);
      const listPaths = mockState.requests
        .filter((r) => r.method === 'GET' && r.pathname.startsWith('/api/v1/contracts/'))
        .map((r) => r.pathname);
      assertCondition(
        listPaths.length > 0 && listPaths.every((p) => p === `/api/v1${amendmentsPath}`),
        `Amendment list must use the contract header UUID, got ${JSON.stringify(listPaths)}`
      );
      return {
        url: page.url(),
        seededRowVisible: true,
        startButtonVisible: true,
        requests: [subscriptionGet, assetsGet, `GET ${listPaths[0]}`],
      };
    });

    // A2: Empty State & HTTP 503 Alert + Retry Recovery
    await runJourney('A2', 'Empty State ("No amendment documents") & HTTP 503 Alert + Retry Recovery', async () => {
      mockState.listMode = 'empty';
      await page.goto(`${baseUrl}${amendmentsPath}`, { waitUntil: 'domcontentloaded' });
      await page.getByText('No amendment documents').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const emptyTableCount = await page.locator('[data-testid="data-table"]').count();
      assertCondition(emptyTableCount === 0, `Expected 0 tables in empty state, got ${emptyTableCount}`);

      mockState.listMode = 'fail503Once';
      allow503ConsoleError = true;
      await page.goto(`${baseUrl}${amendmentsPath}`, { waitUntil: 'domcontentloaded' });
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
      await page.waitForURL((url) => url.pathname === `${amendmentsPath}/new`, { timeout: ACTION_TIMEOUT_MS });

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
      await page.locator('[data-testid="line-subscription-0"]').fill(MOCK_SUBSCRIPTION_UUID);
      await page.locator('[data-testid="line-source-uuid-0"]').fill('22222222-2222-4222-8222-222222222222');
      await page.locator('[data-testid="line-start-qty-0"]').fill('10');
      await page.locator('[data-testid="line-delta-qty-0"]').fill('5');
      await page.locator('[data-testid="line-end-qty-0"]').fill('15');

      // Add Line 1 (ADD)
      await page.locator('[data-testid="add-amendment-line-btn"]').click();
      await page.locator('[data-testid="remove-amendment-line-1"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const line1Action = ((await page.locator('[data-testid="line-action-1"]').textContent()) || '').trim();
      assertCondition(line1Action.includes('ADD'), `Expected line-action-1 to default to ADD, got "${line1Action}"`);

      await page.locator('[data-testid="line-subscription-1"]').fill(MOCK_SUBSCRIPTION_UUID);
      await page.locator('[data-testid="line-start-qty-1"]').fill('0');
      await page.locator('[data-testid="line-delta-qty-1"]').fill('2');
      await page.locator('[data-testid="line-end-qty-1"]').fill('2');

      await page.locator('[data-testid="create-amendment-submit"]').click();
      await page.waitForURL(
        (url) =>
          url.pathname.startsWith(`${amendmentsPath}/`) &&
          /^amd-created-\d+$/.test(url.pathname.slice(amendmentsPath.length + 1)),
        { timeout: ACTION_TIMEOUT_MS }
      );

      assertCondition(mockState.ledger.createCalls.length === 1, `Expected 1 POST create call, got ${mockState.ledger.createCalls.length}`);

      // C20: the submitted form is gone, so focus must land on the new amendment's heading, not document.body.
      const createdHeading = page.locator('h1.page-header-title');
      await createdHeading.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await page
        .waitForFunction(() => document.activeElement?.tagName === 'H1', null, { timeout: ACTION_TIMEOUT_MS })
        .catch(() => undefined);
      const focusAfterCreate = await page.evaluate(() => {
        const active = document.activeElement;
        return {
          tag: active?.tagName ?? null,
          text: (active?.textContent ?? '').trim(),
          tabindex: active?.getAttribute('tabindex') ?? null,
          visible: !!active && active !== document.body && active.getClientRects().length > 0,
        };
      });
      const headingText = ((await createdHeading.textContent()) || '').trim();
      assertCondition(
        focusAfterCreate.tag === 'H1' && focusAfterCreate.visible && focusAfterCreate.text === headingText,
        `Expected focus on the visible amendment heading after create, got ${JSON.stringify(focusAfterCreate)}`
      );
      const call = mockState.ledger.createCalls[0];
      assertCondition(call.idempotencyKey.length > 0, 'Expected non-empty Idempotency-Key header on create');
      assertCondition(
        call.contractId === MOCK_CONTRACT_HEADER_UUID,
        `Create must POST to the contract header UUID, got "${call.contractId}"`
      );
      assertCondition(
        call.payload.lines.every((l) => l.targetSubscriptionId === MOCK_SUBSCRIPTION_UUID),
        `Lines must target the subscription UUID, got ${JSON.stringify(call.payload.lines.map((l) => l.targetSubscriptionId))}`
      );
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
        createContractId: call.contractId,
        idempotencyKey: call.idempotencyKey,
        signatureOptions: optionTexts,
        lineActions: call.payload.lines.map((l) => l.action),
        focusAfterCreate,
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
      await page.goto(`${baseUrl}${amendmentsPath}/amd-open-withdraw`, { waitUntil: 'domcontentloaded' });
      const withdrawBtn = page.locator('[data-testid="withdraw-amendment-btn"]');
      await withdrawBtn.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      // C20: an ordinary deep link must not move focus to the heading (only post-create navigation does).
      const deepLinkFocusTag = await page.evaluate(() => document.activeElement?.tagName ?? null);
      assertCondition(deepLinkFocusTag !== 'H1', `Deep link must not focus the heading, got ${deepLinkFocusTag}`);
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

    // A6: Negative - no usable contract header link
    await runJourney('A6', 'Missing / non-UUID contract link keeps Amendments disabled, no amendment request', async () => {
      const cases = [];
      for (const [id, link] of [[8, 'missing'], [9, 'non-UUID']]) {
        const marker = mockState.requests.length;
        await page.goto(`${baseUrl}/contracts/${id}`, { waitUntil: 'domcontentloaded' });
        const openBtn = page.locator('[data-testid="open-contract-amendments"]');
        await openBtn.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
        await page.getByText('No assets yet').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
        await page
          .locator('[data-testid="amendment-contract-id-missing"]')
          .waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
        assertCondition(await openBtn.isDisabled(), `Amendments must be disabled for a ${link} link`);
        await openBtn.click({ force: true });
        await page.waitForTimeout(500);
        const pathname = new URL(page.url()).pathname;
        assertCondition(pathname === `/contracts/${id}`, `Expected to stay on /contracts/${id}, got ${pathname}`);
        const sent = mockState.requests.slice(marker).filter((r) => r.pathname.includes('/amendments'));
        assertCondition(sent.length === 0, `Expected 0 amendment requests, got ${JSON.stringify(sent)}`);
        cases.push({ subscriptionId: id, link, disabled: true, amendmentRequests: sent.length });
      }
      return { cases };
    });

    // A7: Back to contract round trip through start amendment and amendment detail (in-app clicks only).
    await runJourney('A7', 'Back to contract returns to the originating subscription; deep link falls back to the list', async () => {
      const marker = mockState.requests.length;
      const subscriptionId = String(MOCK_SUBSCRIPTION_ID);
      const visited = [];
      const atAmendmentStep = async (pathname) => {
        await page.waitForURL((url) => url.pathname === pathname, { timeout: ACTION_TIMEOUT_MS });
        const url = new URL(page.url());
        assertCondition(
          url.searchParams.get('subscriptionId') === subscriptionId,
          `Expected ?subscriptionId=${subscriptionId} at ${pathname}, got "${url.search}"`
        );
        visited.push(`${url.pathname}${url.search}`);
      };
      const backToContract = page.getByRole('button', { name: /Back to contract/i });
      const backToAmendments = page.getByRole('button', { name: /Back to amendments/i });

      await page.goto(`${baseUrl}/contracts/${subscriptionId}`, { waitUntil: 'domcontentloaded' });
      await page.locator('[data-testid="open-contract-amendments"]').click();
      await atAmendmentStep(amendmentsPath);
      await page.locator('[data-testid="start-amendment-btn"]').click();
      await atAmendmentStep(`${amendmentsPath}/new`);
      await page.getByRole('button', { name: 'Cancel', exact: true }).click();
      await atAmendmentStep(amendmentsPath);
      await page.locator('[data-testid="data-table"]').getByText('SUB-2026-0007-P001').click();
      await atAmendmentStep(`${amendmentsPath}/amd-seeded-001`);
      await backToAmendments.click();
      await atAmendmentStep(amendmentsPath);

      const beforeBack = mockState.requests.length;
      await backToContract.click();
      await page.waitForURL((url) => url.pathname === `/contracts/${subscriptionId}`, { timeout: ACTION_TIMEOUT_MS });
      await page.locator('[data-testid="open-contract-amendments"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const afterBack = mockState.requests.slice(beforeBack).map((r) => `${r.method} ${r.pathname}${r.search}`);
      assertCondition(
        afterBack.includes(`GET /api/v1/subscriptions/${subscriptionId}`),
        `Back to contract must reload subscription ${subscriptionId}: ${JSON.stringify(afterBack)}`
      );
      visited.push(new URL(page.url()).pathname);

      const fallbacks = [];
      for (const query of ['', '?subscriptionId=abc']) {
        await page.goto(`${baseUrl}${amendmentsPath}${query}`, { waitUntil: 'domcontentloaded' });
        await backToContract.click();
        await page.waitForURL((url) => url.pathname === '/contracts', { timeout: ACTION_TIMEOUT_MS });
        fallbacks.push({ query, landedOn: new URL(page.url()).pathname });
      }

      const bad = mockState.requests.slice(marker).filter((r) => `${r.pathname}${r.search}`.includes('NaN'));
      assertCondition(bad.length === 0, `Expected no NaN requests, got ${JSON.stringify(bad)}`);
      return { visited, fallbacks };
    });
  } finally {
    await browser.close();
  }

  const passed = journeys.filter((j) => j.status === 'PASS').length;
  const failed = journeys.filter((j) => j.status === 'FAIL').length;
  const ok =
    failed === 0 && pageErrors.length === 0 && consoleErrors.length === 0 && mockState.rejected.length === 0;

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
      mockRejectedRequests: mockState.rejected,
      journeys,
    },
  };
}

/**
 * Fails closed: null only for a healthy response that carries the expected data.
 * `check` receives the unwrapped payload and returns a reason string or null.
 */
function classifyLiveResult(result, check) {
  if (result.networkError) return `NETWORK_ERROR: ${result.networkError}`;
  if ([502, 503, 504].includes(result.status)) return `UPSTREAM_UNAVAILABLE_HTTP_${result.status}`;
  if ([401, 403].includes(result.status)) return `AUTH_REQUIRED_HTTP_${result.status}`;
  if (result.status >= 500) return `SERVER_ERROR_HTTP_${result.status}`;
  const body = result.parsed;
  if (result.status !== 200 || body === null || typeof body !== 'object' || body.success === false) {
    return `INVALID_OR_UNHEALTHY_HTTP_${result.status}`;
  }
  // CAM wraps payloads in ApiResponse { success, data }.
  return check(body.success === true ? body.data : body);
}

async function runLiveProbe(baseUrl) {
  const { browser, page } = await launch({ timeoutMs: ACTION_TIMEOUT_MS });
  const browserVersion = browser.version();

  // ZERO page.route mocks installed in --mode=live, and no id or payload comes from this file:
  // every id below is read from a live response, or the probe that needs it fails.
  const probes = [];
  let appReachable = false;
  let appLoadError = null;

  async function probe(path, check) {
    let result;
    try {
      result = await page.evaluate(async (url) => {
        try {
          const res = await fetch(url, { headers: { Accept: 'application/json' } });
          const text = await res.text();
          let parsed = null;
          try {
            parsed = JSON.parse(text);
          } catch {
            parsed = null;
          }
          return { status: res.status, parsed, bodyPreview: text.slice(0, 160), networkError: null };
        } catch (err) {
          return { status: 0, parsed: null, bodyPreview: '', networkError: String(err) };
        }
      }, `${baseUrl}${path}`);
    } catch (err) {
      probes.push({
        path,
        status: 0,
        liveReady: false,
        failClosedReason: `PROBE_EXCEPTION: ${err instanceof Error ? err.message : String(err)}`,
        bodyPreview: '',
      });
      return;
    }
    const failClosedReason = classifyLiveResult(result, check);
    probes.push({
      path,
      status: result.status,
      liveReady: failClosedReason === null,
      failClosedReason,
      bodyPreview: result.bodyPreview,
    });
  }

  function skip(path, failClosedReason) {
    probes.push({ path, status: null, liveReady: false, failClosedReason, bodyPreview: '' });
  }

  try {
    try {
      const resp = await page.goto(baseUrl, { waitUntil: 'domcontentloaded', timeout: ACTION_TIMEOUT_MS });
      appReachable = Boolean(resp && resp.status() >= 200 && resp.status() < 400);
    } catch (err) {
      appLoadError = err instanceof Error ? err.message : String(err);
    }

    let linked = null;
    await probe('/api/v1/subscriptions?page=0&size=50&sort=createdAt,desc', (data) => {
      if (!Array.isArray(data?.content)) return 'UNEXPECTED_SUBSCRIPTION_LIST_SHAPE';
      if (data.content.length === 0) return 'EMPTY_SUBSCRIPTION_LIST';
      linked =
        data.content.find((s) => Number.isInteger(s?.id) && UUID_PATTERN.test(s?.contractId ?? '')) ?? null;
      return linked ? null : 'NO_SUBSCRIPTION_WITH_CONTRACT_HEADER_UUID';
    });

    if (linked) {
      await probe(`/api/v1/subscriptions/${linked.id}`, (data) =>
        data?.id === linked.id && data?.contractId === linked.contractId ? null : 'SUBSCRIPTION_DETAIL_MISMATCH'
      );
      await probe(`/api/v1/contracts/${linked.contractId}/amendments`, (data) =>
        Array.isArray(data?.content) ? null : 'UNEXPECTED_AMENDMENT_LIST_SHAPE'
      );
    } else {
      skip('/api/v1/subscriptions/{id}', 'SKIPPED_NO_LINKED_SUBSCRIPTION');
      skip('/api/v1/contracts/{contractHeaderUuid}/amendments', 'SKIPPED_NO_LINKED_SUBSCRIPTION');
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
