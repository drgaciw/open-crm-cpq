#!/usr/bin/env node
/**
 * DRG-752 ([UI-CRM-SLDS]) Phase 4 Quote Detail + Phase 3 Jev Advisory Panel + Catalog Create
 * Real Chromium Playwright Acceptance Harness.
 *
 * Strictly separates:
 *   --mode=mock  ("MOCKED_TRANSPORT_PROOF") — deterministic Playwright page.route interception
 *                against an isolated local Angular dev server (never hits real backend services).
 *   --mode=live  ("LIVE_SERVICE_PROOF")     — zero page.route mocks; probes real gateway
 *                endpoints (/api/v1/quotes, /api/v1/products, /api/v1/leads) and fails closed
 *                (non-zero exit) on 503/502/504/401/403/500/connection refused/empty fallback.
 *
 * Usage:
 *   node frontend/e2e/uat-drg-752-phase4-jev.mjs --mode=mock --port=4217
 *   node frontend/e2e/uat-drg-752-phase4-jev.mjs --mode=live --port=4217
 *   node frontend/e2e/uat-drg-752-phase4-jev.mjs --mode=mock --base-url=http://127.0.0.1:4217
 *   node frontend/e2e/uat-drg-752-phase4-jev.mjs --help
 */
import { pathToFileURL } from 'node:url';
import { launch, BASE } from './lib/browser.mjs';

const PROOF_MODES = {
  mock: 'MOCKED_TRANSPORT_PROOF',
  live: 'LIVE_SERVICE_PROOF',
};

const ACTION_TIMEOUT_MS = Number(process.env.UAT_DRG752_TIMEOUT_MS) || 15000;

function printHelp() {
  console.log(`DRG-752 Phase 4 Quote Detail + Jev Advisory Panel Playwright Acceptance Harness

Usage:
  node frontend/e2e/uat-drg-752-phase4-jev.mjs [options]

Options:
  --mode=mock|live      Execution mode (default: mock)
                        mock -> MOCKED_TRANSPORT_PROOF (Playwright page.route mocks,
                                seeds XSRF-TOKEN cookie, runs P4-1..COPY-1)
                        live -> LIVE_SERVICE_PROOF (zero mocks; probes /api/v1/quotes,
                                /api/v1/products, /api/v1/leads and fails closed on
                                503/502/504/401/403/500/network error/empty fallback)
  --base-url=<url>      Target Angular app URL (default: UAT_BASE_URL or ${BASE})
  --port=<n>            Shorthand for http://127.0.0.1:<n> when --base-url is omitted
  -h, --help            Print this help message and exit 0

Mock-Mode Journeys (DRG-752 / DEC-018):
  P4-1   Quote Detail PageHeader highlights (Status DRAFT, Total, ARR) & Material tabs
         (Lines, Pricing, Documents) on /quotes/101
  P4-2   quote-lines-table per-row & select-all bulk-select + "Remove selected" +
         invalid inline line edit disables Submit; fixing/saving re-enables Submit
  P4-3   Calculate / Submit / Send toast notifications + HTTP 503 labelled error banner
         with Retry recovery (no silent empty state)
  P3-1   Agent panel states ([data-testid="agent-panel"]): Quote DRAFT expand/collapse +
         tools slot + advisory decision (0 auto-submit), Lead detail collapsible,
         Opportunity/Deal detail labelled disabled, Contact detail & non-DRAFT Quote absent
  JEV-1  Catalog "New Product" dialog create (POST /api/v1/products) + reload /catalog +
         search persistence via GET /api/v1/products/search?q=...
  COPY-1 User-facing navigation uses "Opportunities" (not "Deals")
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

function nowIso() {
  return '2026-12-08T16:30:00Z';
}

function recomputeQuoteTotals(quote) {
  const subtotal = (quote.lineItems || []).reduce((sum, li) => {
    const lineTotal = Number(li.listPrice || 0) * Number(li.quantity || 0);
    li.netPrice = Number(li.listPrice || 0);
    li.totalPrice = lineTotal;
    return sum + lineTotal;
  }, 0);
  quote.subtotal = subtotal;
  quote.totalDiscount = 0;
  quote.totalAmount = subtotal;
  quote.arr = subtotal;
  quote.mrr = Number((subtotal / 12).toFixed(2));
  quote.tcv = subtotal;
  quote.updatedAt = nowIso();
  return quote;
}

async function installMockGateway(page, baseUrl) {
  await page.context().addCookies([
    { name: 'XSRF-TOKEN', value: 'mock-csrf-token', url: baseUrl },
  ]);

  const quotes = new Map([
    [
      101,
      recomputeQuoteTotals({
        id: 101,
        uuid: 'quote-uuid-101',
        quoteNumber: 'Q-2026-0101',
        name: 'Acme Enterprise Expansion',
        customerExternalId: 'ACME-CORP',
        dealType: 'NEW_BUSINESS',
        status: 'DRAFT',
        version: 1,
        currency: 'USD',
        durationInMonths: 12,
        validUntil: '2027-01-31',
        createdAt: nowIso(),
        updatedAt: nowIso(),
        lineItems: [
          {
            id: 201,
            uuid: 'li-uuid-201',
            lineNumber: 1,
            productExternalId: 'ENT-SEAT-01',
            productName: 'Enterprise Platform Seat',
            lineItemType: 'SUBSCRIPTION',
            quantity: 10,
            listPrice: 1200,
            netPrice: 1200,
            totalPrice: 12000,
            discountPercent: 0,
            currency: 'USD',
          },
          {
            id: 202,
            uuid: 'li-uuid-202',
            lineNumber: 2,
            productExternalId: 'SUP-PREM-01',
            productName: 'Premier Support Add-on',
            lineItemType: 'ADD_ON',
            quantity: 2,
            listPrice: 1200,
            netPrice: 1200,
            totalPrice: 2400,
            discountPercent: 0,
            currency: 'USD',
          },
        ],
      }),
    ],
    [
      102,
      recomputeQuoteTotals({
        id: 102,
        uuid: 'quote-uuid-102',
        quoteNumber: 'Q-2026-0102',
        name: 'Globex Approved Renewal',
        customerExternalId: 'GLOBEX-INC',
        dealType: 'RENEWAL',
        status: 'APPROVED',
        version: 3,
        currency: 'USD',
        durationInMonths: 12,
        validUntil: '2027-02-28',
        createdAt: nowIso(),
        updatedAt: nowIso(),
        lineItems: [
          {
            id: 211,
            uuid: 'li-uuid-211',
            lineNumber: 1,
            productExternalId: 'ENT-SEAT-01',
            productName: 'Enterprise Platform Seat',
            lineItemType: 'SUBSCRIPTION',
            quantity: 5,
            listPrice: 1200,
            netPrice: 1200,
            totalPrice: 6000,
            discountPercent: 0,
            currency: 'USD',
          },
        ],
      }),
    ],
    [
      103,
      recomputeQuoteTotals({
        id: 103,
        uuid: 'quote-uuid-103',
        quoteNumber: 'Q-2026-0103',
        name: 'Initech Advisory Draft',
        customerExternalId: 'INITECH-LLC',
        dealType: 'NEW_BUSINESS',
        status: 'DRAFT',
        version: 1,
        currency: 'USD',
        durationInMonths: 12,
        validUntil: '2027-03-31',
        createdAt: nowIso(),
        updatedAt: nowIso(),
        lineItems: [
          {
            id: 221,
            uuid: 'li-uuid-221',
            lineNumber: 1,
            productExternalId: 'ENT-SEAT-01',
            productName: 'Enterprise Platform Seat',
            lineItemType: 'SUBSCRIPTION',
            quantity: 20,
            listPrice: 1200,
            netPrice: 1200,
            totalPrice: 24000,
            discountPercent: 0,
            currency: 'USD',
          },
        ],
      }),
    ],
  ]);

  const quoteDocuments = new Map([
    [
      101,
      [
        {
          id: 501,
          quoteId: 101,
          documentType: 'PROPOSAL',
          fileName: 'Q-2026-0101-Proposal.pdf',
          version: 1,
          fileSize: 48120,
          generatedAt: nowIso(),
        },
      ],
    ],
    [102, []],
    [103, []],
  ]);

  const products = [
    {
      id: 301,
      uuid: 'prod-uuid-301',
      sku: 'ENT-SEAT-01',
      name: 'Enterprise Platform Seat',
      description: 'Core enterprise seat license',
      productType: 'SAAS_SEAT_NAMED',
      category: 'SUBSCRIPTION',
      status: 'ACTIVE',
      listPrice: 1200,
      currency: 'USD',
      billingFrequency: 'ANNUAL',
      configurable: false,
      bundle: false,
      createdAt: nowIso(),
      updatedAt: nowIso(),
    },
  ];
  let nextProductId = 302;

  const leads = new Map([
    [
      201,
      {
        id: 201,
        uuid: 'lead-uuid-201',
        firstName: 'Jordan',
        lastName: 'Rivera',
        email: 'jordan.rivera@acme.example',
        company: 'Acme Corp',
        status: 'QUALIFIED',
        priority: 'HIGH',
        source: 'WEB',
        score: 78,
        scoreSuggestion: null,
        createdAt: nowIso(),
        updatedAt: nowIso(),
      },
    ],
  ]);

  const deals = new Map([
    [
      301,
      {
        id: 301,
        uuid: 'deal-uuid-301',
        name: 'Acme Platform Expansion Opportunity',
        stage: 'PROPOSAL',
        amount: 48000,
        currency: 'USD',
        probability: 65,
        expectedCloseDate: '2027-01-15',
        organizationId: 10,
        organizationName: 'Acme Corp',
        createdAt: nowIso(),
        updatedAt: nowIso(),
      },
    ],
  ]);

  const contacts = new Map([
    [
      401,
      {
        id: 401,
        uuid: 'contact-uuid-401',
        firstName: 'Taylor',
        lastName: 'Morgan',
        email: 'taylor.morgan@acme.example',
        phone: '+1-555-0100',
        title: 'VP Procurement',
        organizationId: 10,
        organizationName: 'Acme Corp',
        createdAt: nowIso(),
        updatedAt: nowIso(),
      },
    ],
  ]);

  const state = {
    failNextQuote103With503: false,
    ledger: {
      bulkRemoveCalls: [],
      lineUpdateCalls: [],
      calculateCalls: [],
      submitCalls: [],
      sendCalls: [],
      tierSuggestionCalls: [],
      productCreateCalls: [],
      productSearchCalls: [],
    },
  };

  await page.route('**/api/v1/**', async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    const pathname = url.pathname;
    const method = req.method().toUpperCase();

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

    // --- Quotes ---
    const quoteMatch = pathname.match(/^\/api\/v1\/quotes\/(\d+)$/);
    if (quoteMatch && method === 'GET') {
      const id = Number(quoteMatch[1]);
      if (id === 103 && state.failNextQuote103With503) {
        state.failNextQuote103With503 = false;
        return json(
          {
            success: false,
            errorCode: 'SERVICE_UNAVAILABLE',
            message: 'Quote service temporarily unavailable (503)',
            timestamp: nowIso(),
          },
          503
        );
      }
      const q = quotes.get(id);
      if (!q) {
        return json({ success: false, message: 'Quote not found', timestamp: nowIso() }, 404);
      }
      return json(cloneJson(q));
    }

    const quoteDocsMatch = pathname.match(/^\/api\/v1\/quotes\/(\d+)\/documents$/);
    if (quoteDocsMatch && method === 'GET') {
      const id = Number(quoteDocsMatch[1]);
      return json(cloneJson(quoteDocuments.get(id) || []));
    }

    const bulkRemoveMatch = pathname.match(/^\/api\/v1\/quotes\/(\d+)\/line-items\/bulk-remove$/);
    if (bulkRemoveMatch && method === 'POST') {
      const id = Number(bulkRemoveMatch[1]);
      const payload = req.postDataJSON() || {};
      state.ledger.bulkRemoveCalls.push({ quoteId: id, payload });
      const q = quotes.get(id);
      if (!q) return json({ message: 'Not found' }, 404);
      const removeSet = new Set(payload.lineItemIds || []);
      q.lineItems = (q.lineItems || []).filter((li) => !removeSet.has(li.id));
      q.version = Number(q.version || 1) + 1;
      recomputeQuoteTotals(q);
      return route.fulfill({ status: 204, body: '' });
    }

    const updateLineMatch = pathname.match(/^\/api\/v1\/quotes\/(\d+)\/line-items\/(\d+)$/);
    if (updateLineMatch && method === 'PUT') {
      const quoteId = Number(updateLineMatch[1]);
      const lineId = Number(updateLineMatch[2]);
      const payload = req.postDataJSON() || {};
      state.ledger.lineUpdateCalls.push({ quoteId, lineId, payload });
      const q = quotes.get(quoteId);
      const li = q?.lineItems?.find((item) => item.id === lineId);
      if (!q || !li) return json({ message: 'Not found' }, 404);
      if (payload.productName !== undefined) li.productName = payload.productName;
      if (payload.quantity !== undefined) li.quantity = Number(payload.quantity);
      if (payload.listPrice !== undefined) li.listPrice = Number(payload.listPrice);
      q.version = Number(q.version || 1) + 1;
      recomputeQuoteTotals(q);
      return json(cloneJson(li));
    }

    const calcMatch = pathname.match(/^\/api\/v1\/quotes\/(\d+)\/calculate$/);
    if (calcMatch && method === 'POST') {
      const id = Number(calcMatch[1]);
      state.ledger.calculateCalls.push({ quoteId: id });
      const q = quotes.get(id);
      if (!q) return json({ message: 'Not found' }, 404);
      recomputeQuoteTotals(q);
      return json(cloneJson(q));
    }

    const submitMatch = pathname.match(/^\/api\/v1\/quotes\/(\d+)\/submit$/);
    if (submitMatch && method === 'POST') {
      const id = Number(submitMatch[1]);
      state.ledger.submitCalls.push({ quoteId: id });
      const q = quotes.get(id);
      if (!q) return json({ message: 'Not found' }, 404);
      q.status = 'IN_REVIEW';
      q.version = Number(q.version || 1) + 1;
      return json(cloneJson(q));
    }

    const sendMatch = pathname.match(/^\/api\/v1\/quotes\/(\d+)\/send$/);
    if (sendMatch && method === 'POST') {
      const id = Number(sendMatch[1]);
      state.ledger.sendCalls.push({ quoteId: id });
      const q = quotes.get(id);
      if (!q) return json({ message: 'Not found' }, 404);
      q.status = 'SENT';
      q.version = Number(q.version || 1) + 1;
      return json(cloneJson(q));
    }

    const tierMatch = pathname.match(/^\/api\/v1\/quotes\/(\d+)\/approvals\/tier-suggestion$/);
    if (tierMatch && method === 'GET') {
      const id = Number(tierMatch[1]);
      state.ledger.tierSuggestionCalls.push({ quoteId: id });
      return json({
        status: 'READY',
        suggestion: {
          value: 'SALES_VP',
          confidence: 0.84,
          probabilities: { DEAL_DESK: 0.12, SALES_VP: 0.84, CFO: 0.04 },
          rubricVersion: 'quote-tier-v1',
          model: 'typesafe/jev-1.13',
          advisory: true,
          computedAt: nowIso(),
        },
      });
    }

    if (pathname === '/api/v1/quotes' && method === 'GET') {
      const all = Array.from(quotes.values()).map(cloneJson);
      return json({
        content: all,
        number: 0,
        size: 20,
        totalElements: all.length,
        totalPages: 1,
      });
    }

    // --- Leads, Deals, Contacts ---
    const leadMatch = pathname.match(/^\/api\/v1\/leads\/(\d+)$/);
    if (leadMatch && method === 'GET') {
      const lead = leads.get(Number(leadMatch[1]));
      return lead ? json(cloneJson(lead)) : json({ message: 'Not found' }, 404);
    }

    const dealMatch = pathname.match(/^\/api\/v1\/deals\/(\d+)$/);
    if (dealMatch && method === 'GET') {
      const deal = deals.get(Number(dealMatch[1]));
      return deal ? json(cloneJson(deal)) : json({ message: 'Not found' }, 404);
    }

    const contactMatch = pathname.match(/^\/api\/v1\/contacts\/(\d+)$/);
    if (contactMatch && method === 'GET') {
      const contact = contacts.get(Number(contactMatch[1]));
      return contact ? json(cloneJson(contact)) : json({ message: 'Not found' }, 404);
    }

    // --- Products / Catalog ---
    if (pathname === '/api/v1/products/search' && method === 'GET') {
      const qTerm = (url.searchParams.get('q') || '').trim().toLowerCase();
      state.ledger.productSearchCalls.push({ q: qTerm });
      const matched = products.filter(
        (p) =>
          p.sku.toLowerCase().includes(qTerm) || p.name.toLowerCase().includes(qTerm)
      );
      return json({
        content: cloneJson(matched),
        number: 0,
        size: 20,
        totalElements: matched.length,
        totalPages: matched.length > 0 ? 1 : 0,
      });
    }

    if (pathname === '/api/v1/products' && method === 'GET') {
      return json({
        content: cloneJson(products),
        number: 0,
        size: 20,
        totalElements: products.length,
        totalPages: 1,
      });
    }

    if (pathname === '/api/v1/products' && method === 'POST') {
      const payload = req.postDataJSON() || {};
      const created = {
        id: nextProductId++,
        uuid: `prod-uuid-${nextProductId}`,
        sku: payload.sku,
        name: payload.name,
        description: payload.description || '',
        productType: payload.productType || 'SAAS_SEAT_NAMED',
        category: payload.category || 'SUBSCRIPTION',
        status: 'ACTIVE',
        listPrice: payload.listPrice ?? 0,
        currency: payload.currency || 'USD',
        billingFrequency: payload.billingFrequency || 'ANNUAL',
        configurable: Boolean(payload.configurable),
        bundle: Boolean(payload.bundle),
        createdAt: nowIso(),
        updatedAt: nowIso(),
      };
      products.push(created);
      state.ledger.productCreateCalls.push({ sku: created.sku, id: created.id });
      return json(cloneJson(created), 201);
    }

    const prodByIdMatch = pathname.match(/^\/api\/v1\/products\/(\d+)$/);
    if (prodByIdMatch && method === 'GET') {
      const prod = products.find((p) => p.id === Number(prodByIdMatch[1]));
      return prod ? json(cloneJson(prod)) : json({ message: 'Not found' }, 404);
    }

    if (
      pathname.startsWith('/api/v1/product-options/') ||
      pathname.startsWith('/api/v1/product-bundles/') ||
      pathname.startsWith('/api/v1/configuration/rules/') ||
      pathname.match(/^\/api\/v1\/product-attributes\/products\/\d+\/values$/)
    ) {
      return json([]);
    }

    if (pathname === '/api/v1/product-attributes' && method === 'GET') {
      return json({ content: [], number: 0, size: 50, totalElements: 0, totalPages: 0 });
    }

    // Default safe empty page/object for any incidental shell calls
    return json({ content: [], number: 0, size: 20, totalElements: 0, totalPages: 0 });
  });

  return state;
}

async function dismissOpenSnackbars(page) {
  const closeBtn = page.locator('.mat-mdc-snack-bar-container button:has-text("Close")');
  if ((await closeBtn.count()) > 0) {
    await closeBtn.first().click().catch(() => {});
    await page.locator('.mat-mdc-snack-bar-container').waitFor({ state: 'hidden', timeout: 3000 }).catch(() => {});
  }
}

async function waitForToastContaining(page, expectedText) {
  const toast = page.locator('.mat-mdc-snack-bar-container').filter({ hasText: expectedText }).first();
  await toast.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
  const text = (await toast.textContent()) || '';
  assertCondition(text.includes(expectedText), `Expected toast containing "${expectedText}", got "${text}"`);
  await dismissOpenSnackbars(page);
  return text.trim();
}

async function runMockJourneys(baseUrl) {
  const { browser, page } = await launch({ timeoutMs: ACTION_TIMEOUT_MS });
  const browserVersion = browser.version();
  const pageErrors = [];
  const consoleErrors = [];
  let allow503ConsoleError = false;

  page.on('pageerror', (err) => pageErrors.push(err.message));
  page.on('console', (msg) => {
    if (msg.type() === 'error') {
      const text = msg.text();
      if (allow503ConsoleError && (text.includes('503') || text.includes('Service Unavailable'))) {
        return;
      }
      consoleErrors.push(text);
    }
  });

  const mockState = await installMockGateway(page, baseUrl);
  const journeys = [];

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
    // P4-1: Quote Detail PageHeader Highlights & Material Tabs
    await runJourney('P4-1', 'Quote Detail PageHeader Highlights & Material Tabs (/quotes/101)', async () => {
      await page.goto(`${baseUrl}/quotes/101`, { waitUntil: 'domcontentloaded' });
      const highlights = page.locator('.page-header-highlights');
      await highlights.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const highlightText = (await highlights.textContent()) || '';
      assertCondition(highlightText.includes('Status'), `Missing Status highlight: ${highlightText}`);
      assertCondition(highlightText.includes('Draft') || highlightText.includes('DRAFT'), `Missing DRAFT status badge: ${highlightText}`);
      assertCondition(highlightText.includes('Total') && highlightText.includes('14,400'), `Missing Total highlight ($14,400): ${highlightText}`);
      assertCondition(highlightText.includes('ARR') && highlightText.includes('14,400'), `Missing ARR highlight ($14,400): ${highlightText}`);

      // Lines tab visible initially
      await page.locator('[data-testid="quote-lines-table"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      // Switch to Pricing tab
      await page.getByRole('tab', { name: 'Pricing' }).click();
      await page.locator('mat-tab-body').nth(1).waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      // Switch to Documents tab and verify scoped document row
      await page.getByRole('tab', { name: 'Documents' }).click();
      await page.getByText('Q-2026-0101-Proposal.pdf').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      // Return to Lines tab
      await page.getByRole('tab', { name: 'Lines' }).click();
      await page.locator('[data-testid="quote-lines-table"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      return { quoteNumber: 'Q-2026-0101', tabsVerified: ['Lines', 'Pricing', 'Documents'] };
    });

    // P4-2: Bulk-Select & Dirty/Error Submit Gate
    await runJourney('P4-2', 'Bulk-Select (quote-lines-table) & Invalid Line Edit Submit Gate', async () => {
      const table = page.locator('[data-testid="quote-lines-table"]');
      await table.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      // Per-row selection (Material moves aria-label onto the inner checkbox input)
      const line2Checkbox = table.getByRole('checkbox', { name: 'Select line Premier Support Add-on' });
      await line2Checkbox.click();
      const bulkBar = page.locator('[data-testid="quote-lines-bulk-actions"]');
      await bulkBar.getByText('1 selected').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      // Select-all toggles 2 selected
      const selectAllCheckbox = table.getByRole('checkbox', { name: 'Select all line items' });
      await selectAllCheckbox.click();
      await bulkBar.getByText('2 selected').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      // Click select-all again to clear, then select only line 2 and click "Remove selected"
      await selectAllCheckbox.click();
      await bulkBar.waitFor({ state: 'hidden', timeout: ACTION_TIMEOUT_MS });
      await line2Checkbox.click();
      await bulkBar.getByText('1 selected').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await bulkBar.getByRole('button', { name: /Remove selected/i }).click();

      // Wait for Premier Support Add-on row to disappear
      await page.getByText('Premier Support Add-on').waitFor({ state: 'hidden', timeout: ACTION_TIMEOUT_MS });
      assertCondition(
        mockState.ledger.bulkRemoveCalls.length === 1 &&
          mockState.ledger.bulkRemoveCalls[0].payload.lineItemIds?.[0] === 202,
        `Expected bulk-remove call for line 202, got ${JSON.stringify(mockState.ledger.bulkRemoveCalls)}`
      );

      // Inline edit remaining line -> clear Qty -> Submit disabled
      const submitBtn = page.getByRole('button', { name: /^Submit$/ });
      await submitBtn.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      assertCondition(await submitBtn.isEnabled(), 'Submit should be enabled before invalid line edit');

      await table.getByRole('button', { name: /^Edit$/ }).first().click();
      const qtyInput = table.getByLabel('Qty');
      await qtyInput.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await qtyInput.fill('');
      await qtyInput.blur();

      const saveBtnDisabled = table.locator('button:has-text("Save")[disabled]');
      await saveBtnDisabled.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await page.locator('button:has-text("Submit")[disabled]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      // Fix Qty -> Save re-enables -> save -> Submit re-enables
      await qtyInput.fill('12');
      await qtyInput.blur();
      const saveBtnEnabled = table.locator('button:has-text("Save"):not([disabled])');
      await saveBtnEnabled.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await saveBtnEnabled.click();
      await qtyInput.waitFor({ state: 'hidden', timeout: ACTION_TIMEOUT_MS });
      await page.locator('button:has-text("Submit"):not([disabled])').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      assertCondition(mockState.ledger.lineUpdateCalls.length === 1, 'Expected 1 PUT line-items update call');

      return {
        bulkRemovedLineIds: mockState.ledger.bulkRemoveCalls[0].payload.lineItemIds,
        invalidEditDisabledSubmit: true,
        savedQty: 12,
      };
    });

    // P4-3: Calculate / Submit / Send Toasts & HTTP 503 Labelled Error Banner + Retry
    await runJourney('P4-3', 'Calculate / Submit / Send Toasts & HTTP 503 Labelled Error Banner + Retry', async () => {
      // Calculate toast on /quotes/101
      await page.getByRole('button', { name: /^Calculate$/ }).click();
      const calcToast = await waitForToastContaining(page, 'Pricing recalculated.');

      // Submit toast on /quotes/101
      await page.getByRole('button', { name: /^Submit$/ }).click();
      const submitToast = await waitForToastContaining(page, 'Quote submitted for review.');

      // Send toast on APPROVED /quotes/102
      await page.goto(`${baseUrl}/quotes/102`, { waitUntil: 'domcontentloaded' });
      const sendBtn = page.getByRole('button', { name: /^Send$/ });
      await sendBtn.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await sendBtn.click();
      const sendToast = await waitForToastContaining(page, 'Quote sent to customer.');

      // HTTP 503 labelled error banner + Retry on /quotes/103
      mockState.failNextQuote103With503 = true;
      allow503ConsoleError = true;
      await page.goto(`${baseUrl}/quotes/103`, { waitUntil: 'domcontentloaded' });
      const errorBanner = page.locator('.error-banner[role="alert"]');
      await errorBanner.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const bannerText = (await errorBanner.textContent()) || '';
      assertCondition(bannerText.toLowerCase().includes('unavailable') || bannerText.includes('503'), `Expected 503 labelled error banner, got: ${bannerText}`);
      await dismissOpenSnackbars(page);
      allow503ConsoleError = false;

      // Retry recovers cleanly
      await errorBanner.getByRole('button', { name: /^Retry$/ }).click();
      await page.locator('.page-header-highlights').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      assertCondition((await errorBanner.count()) === 0, 'Error banner must clear after Retry succeeds');

      return {
        toasts: { calculate: calcToast, submit: submitToast, send: sendToast },
        error503BannerLabelled: true,
        retryRecoveredQuote: 'Q-2026-0103',
      };
    });

    // P3-1: Agent Panel States across Quote DRAFT, Lead, Deal (disabled), Contact & Non-DRAFT Quote (absent)
    await runJourney('P3-1', 'Agent Panel States (Quote DRAFT, Lead collapsible, Deal disabled, Contact/Non-DRAFT absent)', async () => {
      // Currently on DRAFT /quotes/103
      const submitCountBefore = mockState.ledger.submitCalls.length;
      const panel = page.locator('[data-testid="agent-panel"]');
      await panel.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const panelTitle = (await panel.locator('.agent-panel__title').textContent()) || '';
      assertCondition(panelTitle.includes('Approval tier advisory'), `Unexpected Quote panel title: ${panelTitle}`);
      assertCondition(((await panel.textContent()) || '').includes('Advisory, not a decision'), 'Missing advisory chip text');

      // Collapse & expand (wait for Angular OnPush / CDK accordion DOM update)
      const toggle = panel.locator('button.agent-panel__toggle');
      await panel.locator('button.agent-panel__toggle[aria-expanded="true"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await toggle.click();
      await panel.locator('button.agent-panel__toggle[aria-expanded="false"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await panel.locator('.agent-panel__body').waitFor({ state: 'hidden', timeout: ACTION_TIMEOUT_MS });
      await toggle.click();
      await panel.locator('button.agent-panel__toggle[aria-expanded="true"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      // Tools slot: request advisory tier suggestion + Accept decision (verify 0 auto-submit!)
      await panel.getByRole('button', { name: /Suggest approval tier/i }).click();
      await panel.getByText('Sales VP').first().waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await page.locator('[data-testid="advisory-chip"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await panel.getByRole('button', { name: /^Accept$/ }).click();
      await page.locator('[data-testid="advisory-recorded"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await dismissOpenSnackbars(page);
      assertCondition(
        mockState.ledger.submitCalls.length === submitCountBefore,
        'Accepting advisory must NEVER auto-submit the quote'
      );

      // Lead Detail (/leads/201): present & collapsible
      await page.goto(`${baseUrl}/leads/201`, { waitUntil: 'domcontentloaded' });
      await panel.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      assertCondition(((await panel.locator('.agent-panel__title').textContent()) || '').includes('Lead scoring'), 'Expected Lead scoring panel');
      const leadToggle = panel.locator('button.agent-panel__toggle');
      await leadToggle.click();
      await panel.locator('button.agent-panel__toggle[aria-expanded="false"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await leadToggle.click();
      await panel.locator('button.agent-panel__toggle[aria-expanded="true"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      // Opportunity/Deal Detail (/deals/301): labelled disabled state
      await page.goto(`${baseUrl}/deals/301`, { waitUntil: 'domcontentloaded' });
      await panel.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const dealPanelText = (await panel.textContent()) || '';
      assertCondition(
        dealPanelText.includes('AI advice is not turned on for this area.'),
        `Expected labelled disabled message on Deal detail, got: ${dealPanelText}`
      );
      await page.locator('[data-testid="advisory-chip-off"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      // Absent state #1: Contact detail (/contacts/401)
      await page.goto(`${baseUrl}/contacts/401`, { waitUntil: 'domcontentloaded' });
      await page.getByText('Taylor Morgan').first().waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const contactPanelCount = await panel.count();
      assertCondition(contactPanelCount === 0, `Expected 0 agent panels on Contact detail, found ${contactPanelCount}`);

      // Absent state #2: Non-DRAFT Quote (/quotes/102, status SENT)
      await page.goto(`${baseUrl}/quotes/102`, { waitUntil: 'domcontentloaded' });
      await page.locator('.page-header-highlights').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const nonDraftQuotePanelCount = await panel.count();
      assertCondition(nonDraftQuotePanelCount === 0, `Expected 0 agent panels on SENT Quote detail, found ${nonDraftQuotePanelCount}`);

      return {
        quoteDraftPanelExpandedCollapsedAndDecided: true,
        quoteDraftAutoSubmitCount: mockState.ledger.submitCalls.length - submitCountBefore,
        leadPanelPresentAndCollapsible: true,
        dealPanelDisabledAndLabelled: true,
        contactDetailPanelCount: contactPanelCount,
        sentQuotePanelCount: nonDraftQuotePanelCount,
      };
    });

    // JEV-1: Catalog Create & Reload Persistence Flow
    await runJourney('JEV-1', 'Catalog New Product Create & Reload Search Persistence (/catalog)', async () => {
      const sku = 'UAT-DRG752-001';
      await page.goto(`${baseUrl}/catalog`, { waitUntil: 'domcontentloaded' });
      await page.locator('[data-testid="data-table"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      await page.getByRole('button', { name: /New Product/i }).click();
      const dialog = page.locator('cpq-product-create-dialog');
      await dialog.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      await dialog.getByLabel('SKU').fill(sku);
      await dialog.getByLabel('Name').fill('DRG-752 Advisory Seat');

      const productTypeSelect = dialog.locator('mat-select[aria-label="Product type"]');
      await productTypeSelect.click();
      const seatOption = page.getByRole('option', { name: 'SaaS Named Seat' });
      await seatOption.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await seatOption.click();
      await productTypeSelect.getByText('SaaS Named Seat').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      const categorySelect = dialog.locator('mat-select[aria-label="Category"]');
      await categorySelect.click();
      const subOption = page.getByRole('option', { name: 'Subscription' });
      await subOption.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await subOption.click();
      await categorySelect.getByText('Subscription').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });

      await dialog.getByLabel('List price').fill('149');
      await dialog.getByLabel('Currency').fill('USD');
      const createBtn = dialog.locator('button:has-text("Create"):not([disabled])');
      await createBtn.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      await createBtn.click();

      await waitForToastContaining(page, 'Product created');
      await page.waitForURL(/\/catalog\/\d+/, { timeout: ACTION_TIMEOUT_MS });
      assertCondition(
        mockState.ledger.productCreateCalls.some((c) => c.sku === sku),
        `Expected POST /api/v1/products for ${sku}`
      );

      // Reload /catalog and verify search persistence via GET /api/v1/products/search?q=...
      await page.goto(`${baseUrl}/catalog`, { waitUntil: 'domcontentloaded' });
      await page.locator('[data-testid="data-table"]').waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const searchInput = page.locator('input.search-input[placeholder="Search by name or SKU..."]');
      const searchRespPromise = page.waitForResponse(
        (res) => res.url().includes('/api/v1/products/search') && res.status() === 200,
        { timeout: ACTION_TIMEOUT_MS }
      );
      await searchInput.fill(sku);
      await searchRespPromise;

      await page.locator('[data-testid="data-table"]').getByText(sku).waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      assertCondition(
        mockState.ledger.productSearchCalls.some((c) => c.q === sku.toLowerCase()),
        `Expected GET /api/v1/products/search?q=${sku}, got ${JSON.stringify(mockState.ledger.productSearchCalls)}`
      );

      return { createdSku: sku, searchPersistenceVerified: true };
    });

    // COPY-1: Opportunities Copy Check
    await runJourney('COPY-1', 'Navigation Copy Uses "Opportunities" (Not "Deals")', async () => {
      const oppNav = page.locator('[data-testid="nav-opportunities"]');
      await oppNav.waitFor({ state: 'visible', timeout: ACTION_TIMEOUT_MS });
      const oppLabel = ((await oppNav.textContent()) || '').trim();
      assertCondition(oppLabel === 'Opportunities', `Expected nav label "Opportunities", got "${oppLabel}"`);

      const navTabsText = ((await page.locator('.nav-tabs, nav').first().textContent()) || '');
      assertCondition(!/\bDeals\b/.test(navTabsText), `Found forbidden "Deals" copy in navigation: ${navTabsText}`);

      return { navLabel: oppLabel, forbiddenDealsCopyCount: 0 };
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
    '/api/v1/quotes?page=0&size=1',
    '/api/v1/products?page=0&size=1',
    '/api/v1/leads?page=0&size=1',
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

        const hasValidJsonPayload =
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
              : !hasValidJsonPayload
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
