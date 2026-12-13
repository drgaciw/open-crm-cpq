#!/usr/bin/env node
/**
 * DRG-711 ([UI-CPQ-01.7]) CPQ Quote Wizard browser journey acceptance harness.
 *
 * Strictly separates:
 *   --mode=mock  ("MOCKED_TRANSPORT_PROOF") — deterministic Playwright route interception
 *                against a local Angular dev server (never hits real backend services).
 *   --mode=live  ("LIVE_SERVICE_PROOF")     — zero page.route mocks; probes the real
 *                gateway/quote-service and fails closed on 503/502/504/401/network/empty
 *                fallback (never treats empty lists or 503 fallbacks as live success).
 *
 * Usage:
 *   node frontend/e2e/uat-cpq-wizard.mjs --mode=mock --base-url=http://localhost:4307
 *   node frontend/e2e/uat-cpq-wizard.mjs --mode=mock --port=4307
 *   node frontend/e2e/uat-cpq-wizard.mjs --mode=live --base-url=http://localhost:4200
 *   node frontend/e2e/uat-cpq-wizard.mjs --help
 */
import { pathToFileURL } from 'node:url';
import { launch, BASE } from './lib/browser.mjs';

const PROOF_MODES = {
  mock: 'MOCKED_TRANSPORT_PROOF',
  live: 'LIVE_SERVICE_PROOF',
};

const ACTION_TIMEOUT_MS = Number(process.env.UAT_WIZARD_STEP_TIMEOUT_MS) || 15000;

function printHelp() {
  console.log(`DRG-711 CPQ Quote Wizard Browser Journey Acceptance Harness

Usage:
  node frontend/e2e/uat-cpq-wizard.mjs [options]

Options:
  --mode=mock|live      Execution mode (default: mock)
                        mock -> MOCKED_TRANSPORT_PROOF (Playwright page.route mocks,
                                seeds XSRF-TOKEN cookie, runs J1..J6)
                        live -> LIVE_SERVICE_PROOF (zero mocks; probes
                                /api/v1/quotes?page=0&size=1 and fails closed on
                                503/502/504/401/network error/empty fallback)
  --base-url=<url>      Target Angular app URL (default: UAT_BASE_URL or ${BASE})
  --port=<n>            Shorthand for http://localhost:<n> when --base-url is omitted
  -h, --help            Print this help message and exit 0

Mock-Mode Journeys (DEC-011 Gate 5 / DRG-711):
  J1  Happy Path: S1 Context -> S2 Configure (product + bundle) -> S3 Price ->
      S4 Submit -> Approval (approve -> send -> accept) -> Handoff & capability limits
      (asserts 0 /api/v1/approvals/** writes, 0 kickoff buttons, Opportunities copy)
  J2  Reload & URL-Only Resume (clears localStorage & sessionStorage before reload;
      asserts server quote/stage/lines restore intact with 0 browser storage keys)
  J3  Stale Price Refusal + Recalculate (commercial term edit -> save -> fail-closed
      submit disabled -> recalculate -> submit re-enabled)
  J4  HTTP 403 Denied Action (permission denied on approve keeps quote IN_REVIEW)
  J5  HTTP 409 Version Conflict + Reload Recovery (QUOTE_VERSION_CONFLICT banner ->
      Reload quote restores bumped server version & line IDs)
  J6  Keyboard Navigation (roving tabindex ArrowRight/End/Home/ArrowLeft) &
      503/Error Recovery (quote load 503 retry + handoff documents 503 retry)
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
    resolvedBaseUrl = `http://localhost:${numericPort}`;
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

function nowIso() {
  return '2026-12-07T21:30:00Z';
}

function cloneJson(value) {
  return JSON.parse(JSON.stringify(value));
}

function assertCondition(condition, message) {
  if (!condition) {
    throw new Error(message);
  }
}

/**
 * Stateful in-memory mock gateway router for `--mode=mock`.
 * Handles all CPQ Quote Wizard endpoints with authoritative server IDs, version bumps,
 * fault-injection hooks, and a strict request ledger enforcing zero `/api/v1/approvals/**` writes.
 */
export async function installWizardMocks(page, baseUrl) {
  await page.context().addCookies([
    { name: 'XSRF-TOKEN', value: 'mock-csrf-token', url: baseUrl },
  ]);

  const catalogProducts = [
    {
      id: 10,
      uuid: 'prod-uuid-10',
      sku: 'ENT-SEAT-01',
      name: 'Enterprise Platform Seat',
      productType: 'SUBSCRIPTION',
      category: 'SOFTWARE',
      status: 'ACTIVE',
      listPrice: 1200,
      currency: 'USD',
      billingFrequency: 'ANNUAL',
      unitOfMeasure: 'SEAT',
      createdAt: nowIso(),
      updatedAt: nowIso(),
    },
    {
      id: 11,
      uuid: 'prod-uuid-11',
      sku: 'PREM-SUP-01',
      name: '24x7 Premium Support',
      productType: 'SERVICE',
      category: 'SUPPORT',
      status: 'ACTIVE',
      listPrice: 300,
      currency: 'USD',
      billingFrequency: 'ANNUAL',
      unitOfMeasure: 'UNIT',
      createdAt: nowIso(),
      updatedAt: nowIso(),
    },
  ];

  const productBundles = [
    {
      id: 20,
      uuid: 'bundle-uuid-20',
      name: 'Enterprise Launch Bundle',
      description: 'Includes 24x7 Premium Support',
      productId: 10,
      items: [
        {
          id: 201,
          productId: 11,
          quantity: 1,
          sortOrder: 1,
        },
      ],
      createdAt: nowIso(),
      updatedAt: nowIso(),
    },
  ];

  const priceBooks = [
    {
      id: 30,
      uuid: 'pb-uuid-30',
      name: 'North America Enterprise Price Book',
      region: 'NA',
      currency: 'USD',
      isDefault: true,
      createdAt: nowIso(),
      updatedAt: nowIso(),
    },
  ];

  let nextQuoteId = 1001;
  let nextLineId = 501;
  let nextDocId = 901;

  const quotes = new Map();
  const documentsByQuote = new Map();
  const faults = {
    once: [],
  };

  const ledger = {
    requests: [],
    approvalDirectCalls: [],
    approvalDirectWrites: [],
  };

  function makeLine(overrides = {}) {
    const id = overrides.id ?? nextLineId++;
    return {
      id,
      uuid: overrides.uuid ?? `line-uuid-${id}`,
      productExternalId: overrides.productExternalId ?? `SKU-${id}`,
      productName: overrides.productName ?? `Product ${id}`,
      productType: overrides.productType ?? 'SUBSCRIPTION',
      quantity: overrides.quantity ?? 1,
      unitOfMeasure: overrides.unitOfMeasure ?? 'SEAT',
      listPrice: overrides.listPrice ?? 1200,
      billingFrequency: overrides.billingFrequency ?? 'ANNUAL',
      sortOrder: overrides.sortOrder ?? id,
      lineNumber: overrides.lineNumber ?? id,
      createdAt: nowIso(),
      updatedAt: nowIso(),
      ...overrides,
    };
  }

  function makeQuote(overrides = {}) {
    const id = overrides.id ?? nextQuoteId++;
    const quote = {
      id,
      uuid: overrides.uuid ?? `quote-uuid-${id}`,
      quoteNumber: overrides.quoteNumber ?? `Q-2026-${id}`,
      name: overrides.name ?? `Wizard Quote ${id}`,
      customerExternalId: overrides.customerExternalId ?? 'CUST-ACME-55',
      dealExternalId: overrides.dealExternalId ?? '101',
      status: overrides.status ?? 'DRAFT',
      approvalState: overrides.approvalState ?? 'NONE',
      dealType: overrides.dealType ?? 'NEW',
      currency: overrides.currency ?? 'USD',
      region: overrides.region ?? 'NA',
      durationInMonths: overrides.durationInMonths ?? 12,
      validUntil: overrides.validUntil ?? '2027-03-31',
      notes: overrides.notes ?? '',
      rampScheduleStale: overrides.rampScheduleStale ?? false,
      lineItems: overrides.lineItems ? cloneJson(overrides.lineItems) : [],
      version: overrides.version ?? 1,
      createdAt: nowIso(),
      updatedAt: nowIso(),
      ...overrides,
    };
    quotes.set(quote.id, quote);
    if (!documentsByQuote.has(quote.id)) {
      documentsByQuote.set(quote.id, [
        {
          id: nextDocId++,
          uuid: `doc-uuid-${quote.id}`,
          quoteId: quote.id,
          documentType: 'PROPOSAL',
          fileName: `${quote.quoteNumber}-proposal.pdf`,
          contentType: 'application/pdf',
          fileSize: 48120,
          generatedBy: 'uat-harness',
          createdAt: nowIso(),
        },
      ]);
    }
    return quote;
  }

  function priceQuoteServerSide(quote) {
    const durationFactor = Math.max(1, Number(quote.durationInMonths || 12)) / 12;
    let subtotal = 0;
    let totalDiscount = 0;
    quote.lineItems = (quote.lineItems ?? []).map((line) => {
      const listPrice = Number(line.listPrice ?? 0);
      const qty = Math.max(1, Number(line.quantity ?? 1));
      const lineGross = Number((listPrice * qty * durationFactor).toFixed(2));
      const discountAmount = Number((lineGross * 0.1).toFixed(2));
      const netPrice = Number((listPrice * 0.9).toFixed(2));
      const extendedAmount = Number((lineGross - discountAmount).toFixed(2));
      subtotal = Number((subtotal + lineGross).toFixed(2));
      totalDiscount = Number((totalDiscount + discountAmount).toFixed(2));
      return {
        ...line,
        discountRate: 0.1,
        discountAmount,
        netPrice,
        extendedAmount,
        pricingExplanationCode: 'STANDARD_DISCOUNT_10',
        updatedAt: nowIso(),
      };
    });
    const totalAmount = Number((subtotal - totalDiscount).toFixed(2));
    const arr = Number((totalAmount / durationFactor).toFixed(2));
    quote.subtotal = subtotal;
    quote.totalDiscount = totalDiscount;
    quote.totalTax = 0;
    quote.totalAmount = totalAmount;
    quote.arr = arr;
    quote.tcv = totalAmount;
    quote.acv = arr;
    quote.exitArr = arr;
    quote.rampScheduleStale = false;
    quote.version = Number(quote.version ?? 1) + 1;
    quote.updatedAt = nowIso();
    return quote;
  }

  function seedPricedQuote(overrides = {}) {
    const lines = overrides.lineItems ?? [makeLine({ listPrice: 1200, quantity: 1 })];
    const quote = makeQuote({ ...overrides, lineItems: lines });
    priceQuoteServerSide(quote);
    if (overrides.version !== undefined) {
      quote.version = overrides.version;
    }
    if (overrides.status !== undefined) {
      quote.status = overrides.status;
    }
    if (overrides.approvalState !== undefined) {
      quote.approvalState = overrides.approvalState;
    }
    if (overrides.rampScheduleStale !== undefined) {
      quote.rampScheduleStale = overrides.rampScheduleStale;
    }
    if ('totalAmount' in overrides && overrides.totalAmount === undefined) {
      delete quote.totalAmount;
    }
    return quote;
  }

  function injectOnce(matcher, responder) {
    faults.once.push({ matcher, responder });
  }

  function consumeFault(method, pathname) {
    const idx = faults.once.findIndex((entry) => entry.matcher(method, pathname));
    if (idx === -1) {
      return null;
    }
    const [entry] = faults.once.splice(idx, 1);
    return entry.responder;
  }

  function clearFaults() {
    faults.once.length = 0;
  }

  await page.route('**/api/**', async (route) => {
    const request = route.request();
    const method = request.method().toUpperCase();
    const url = new URL(request.url());
    const pathname = url.pathname;

    const fulfillJson = (status, body) => {
      ledger.requests.push({ method, pathname, status });
      return route.fulfill({
        status,
        contentType: 'application/json',
        body: status === 204 ? '' : JSON.stringify(body),
      });
    };

    // Audit & forbid direct approval-routing endpoint calls
    if (/^\/api\/v1\/approvals(\/|$)/.test(pathname)) {
      ledger.approvalDirectCalls.push({ method, pathname });
      if (method !== 'GET' && method !== 'HEAD' && method !== 'OPTIONS') {
        ledger.approvalDirectWrites.push({ method, pathname });
        return fulfillJson(403, {
          errorCode: 'DIRECT_APPROVAL_WRITE_FORBIDDEN',
          message: 'Direct /api/v1/approvals writes are prohibited from the quote wizard.',
        });
      }
      return fulfillJson(200, { content: [], number: 0, size: 20, totalElements: 0, totalPages: 0 });
    }

    // Check one-shot fault injectors before normal route handling
    const faultResponder = consumeFault(method, pathname);
    if (faultResponder) {
      const { status, body } = faultResponder({ method, pathname, quotes });
      return fulfillJson(status, body);
    }

    // CSRF bootstrap
    if (pathname === '/api/v1/csrf' && method === 'GET') {
      return fulfillJson(200, { token: 'mock-csrf-token' });
    }

    // Catalog products (list & search)
    if ((pathname === '/api/v1/products' || pathname === '/api/v1/products/search') && method === 'GET') {
      const query = (url.searchParams.get('q') ?? '').trim().toLowerCase();
      const filtered = query
        ? catalogProducts.filter(
            (p) => p.name.toLowerCase().includes(query) || p.sku.toLowerCase().includes(query),
          )
        : catalogProducts;
      return fulfillJson(200, {
        content: filtered,
        number: 0,
        size: 20,
        totalElements: filtered.length,
        totalPages: 1,
      });
    }

    // Product bundles
    if (pathname === '/api/v1/product-bundles' && method === 'GET') {
      return fulfillJson(200, {
        content: productBundles,
        number: 0,
        size: 20,
        totalElements: productBundles.length,
        totalPages: 1,
      });
    }

    // Read-only price books
    if (pathname === '/api/v1/price-books' && method === 'GET') {
      const region = (url.searchParams.get('region') ?? '').trim().toUpperCase();
      const filtered = region
        ? priceBooks.filter((pb) => (pb.region ?? '').toUpperCase() === region)
        : priceBooks;
      return fulfillJson(200, {
        content: filtered.length > 0 ? filtered : priceBooks,
        number: 0,
        size: 10,
        totalElements: filtered.length > 0 ? filtered.length : priceBooks.length,
        totalPages: 1,
      });
    }

    // Create draft quote: POST /api/v1/quotes
    if (pathname === '/api/v1/quotes' && method === 'POST') {
      const body = request.postDataJSON() ?? {};
      const created = makeQuote({
        name: String(body.name || 'Draft Quote').trim(),
        customerExternalId: String(body.customerExternalId || 'CUST-DEFAULT').trim(),
        dealExternalId: body.dealExternalId ? String(body.dealExternalId) : undefined,
        currency: String(body.currency || 'USD').trim().toUpperCase(),
        region: String(body.region || 'NA').trim(),
        durationInMonths: Number(body.durationInMonths || 12),
        notes: body.notes ? String(body.notes) : '',
        status: 'DRAFT',
        approvalState: 'NONE',
        lineItems: [],
        version: 1,
      });
      delete created.totalAmount;
      return fulfillJson(201, cloneJson(created));
    }

    // List quotes: GET /api/v1/quotes
    if (pathname === '/api/v1/quotes' && method === 'GET') {
      const list = Array.from(quotes.values()).map(cloneJson);
      return fulfillJson(200, {
        content: list,
        number: 0,
        size: 20,
        totalElements: list.length,
        totalPages: 1,
      });
    }

    // Quote item & sub-resource routes: /api/v1/quotes/:id...
    const quoteMatch = pathname.match(/^\/api\/v1\/quotes\/(\d+)(\/.*)?$/);
    if (quoteMatch) {
      const quoteId = Number(quoteMatch[1]);
      const suffix = quoteMatch[2] || '';
      const quote = quotes.get(quoteId);

      if (!quote) {
        return fulfillJson(404, {
          errorCode: 'QUOTE_NOT_FOUND',
          message: `Quote #${quoteId} not found`,
        });
      }

      // GET /api/v1/quotes/:id
      if (suffix === '' && method === 'GET') {
        return fulfillJson(200, cloneJson(quote));
      }

      // PUT /api/v1/quotes/:id (commercial terms update)
      if (suffix === '' && method === 'PUT') {
        const body = request.postDataJSON() ?? {};
        if (typeof body.name === 'string' && body.name.trim()) {
          quote.name = body.name.trim();
        }
        if (typeof body.durationInMonths === 'number' && Number.isFinite(body.durationInMonths)) {
          quote.durationInMonths = body.durationInMonths;
        }
        if (typeof body.region === 'string') {
          quote.region = body.region.trim();
        }
        if (typeof body.validUntil === 'string') {
          quote.validUntil = body.validUntil.trim();
        }
        if (typeof body.notes === 'string') {
          quote.notes = body.notes;
        }
        if (typeof body.currency === 'string' && body.currency.trim()) {
          quote.currency = body.currency.trim().toUpperCase();
        }
        quote.version = Number(quote.version ?? 1) + 1;
        quote.updatedAt = nowIso();
        return fulfillJson(200, cloneJson(quote));
      }

      // POST /api/v1/quotes/:id/line-items
      if (suffix === '/line-items' && method === 'POST') {
        const body = request.postDataJSON() ?? {};
        const line = makeLine({
          productExternalId: String(body.productExternalId || 'SKU-UNKNOWN'),
          productName: body.productName ? String(body.productName) : String(body.productExternalId || 'Product'),
          productType: body.productType ? String(body.productType) : 'SUBSCRIPTION',
          quantity: Math.max(1, Number(body.quantity || 1)),
          unitOfMeasure: body.unitOfMeasure ? String(body.unitOfMeasure) : 'UNIT',
          listPrice: Number(body.listPrice ?? 0),
          billingFrequency: body.billingFrequency ? String(body.billingFrequency) : 'ANNUAL',
          notes: body.notes ? String(body.notes) : undefined,
          sortOrder: (quote.lineItems?.length ?? 0) + 1,
          lineNumber: (quote.lineItems?.length ?? 0) + 1,
        });
        quote.lineItems = [...(quote.lineItems ?? []), line];
        delete quote.totalAmount;
        delete quote.subtotal;
        delete quote.totalDiscount;
        delete quote.arr;
        delete quote.tcv;
        delete quote.acv;
        quote.version = Number(quote.version ?? 1) + 1;
        quote.updatedAt = nowIso();
        return fulfillJson(201, cloneJson(line));
      }

      // PUT/DELETE /api/v1/quotes/:id/line-items/:lineId
      const lineMatch = suffix.match(/^\/line-items\/(\d+)$/);
      if (lineMatch) {
        const lineId = Number(lineMatch[1]);
        if (method === 'PUT') {
          const body = request.postDataJSON() ?? {};
          const idx = (quote.lineItems ?? []).findIndex((l) => l.id === lineId);
          if (idx === -1) {
            return fulfillJson(404, { errorCode: 'LINE_ITEM_NOT_FOUND', message: 'Line not found' });
          }
          const updatedLine = {
            ...quote.lineItems[idx],
            quantity: Math.max(1, Number(body.quantity ?? quote.lineItems[idx].quantity)),
            updatedAt: nowIso(),
          };
          quote.lineItems[idx] = updatedLine;
          delete quote.totalAmount;
          quote.version = Number(quote.version ?? 1) + 1;
          quote.updatedAt = nowIso();
          return fulfillJson(200, cloneJson(updatedLine));
        }
        if (method === 'DELETE') {
          quote.lineItems = (quote.lineItems ?? []).filter((l) => l.id !== lineId);
          delete quote.totalAmount;
          quote.version = Number(quote.version ?? 1) + 1;
          quote.updatedAt = nowIso();
          return fulfillJson(204, null);
        }
      }

      // POST /api/v1/quotes/:id/calculate
      if (suffix === '/calculate' && method === 'POST') {
        priceQuoteServerSide(quote);
        return fulfillJson(200, cloneJson(quote));
      }

      // Approval routing is server-derived. The client then reads the updated quote.
      if (suffix === '/approvals' && method === 'POST') {
        const body = request.postDataJSON() ?? {};
        if (body.expectedVersion !== quote.version || Object.keys(body).length !== 1) {
          return fulfillJson(400, { message: 'Expected only the current quote version' });
        }
        quote.status = 'PENDING_APPROVAL';
        quote.approvalState = 'PENDING';
        quote.approvalTier = 'SALES_VP';
        quote.version += 1;
        quote.updatedAt = nowIso();
        return fulfillJson(200, {
          id: 701, uuid: 'apr-701', quoteId, tier: quote.approvalTier,
          status: 'PENDING', requestedBy: 'rep-1', createdAt: quote.updatedAt,
        });
      }

      // POST /api/v1/quotes/:id/approve
      if (suffix === '/approve' && method === 'POST') {
        quote.status = 'APPROVED';
        quote.approvalState = 'APPROVED';
        quote.version = Number(quote.version ?? 1) + 1;
        quote.updatedAt = nowIso();
        return fulfillJson(200, cloneJson(quote));
      }

      // POST /api/v1/quotes/:id/reject
      if (suffix === '/reject' && method === 'POST') {
        quote.status = 'REJECTED';
        quote.approvalState = 'REJECTED';
        quote.version = Number(quote.version ?? 1) + 1;
        quote.updatedAt = nowIso();
        return fulfillJson(200, cloneJson(quote));
      }

      // POST /api/v1/quotes/:id/send
      if (suffix === '/send' && method === 'POST') {
        quote.status = 'SENT';
        quote.version = Number(quote.version ?? 1) + 1;
        quote.updatedAt = nowIso();
        return fulfillJson(200, cloneJson(quote));
      }

      // POST /api/v1/quotes/:id/accept
      if (suffix === '/accept' && method === 'POST') {
        quote.status = 'ACCEPTED';
        quote.version = Number(quote.version ?? 1) + 1;
        quote.updatedAt = nowIso();
        return fulfillJson(200, cloneJson(quote));
      }

      // GET /api/v1/quotes/:id/documents
      if (suffix === '/documents' && method === 'GET') {
        return fulfillJson(200, cloneJson(documentsByQuote.get(quoteId) ?? []));
      }

      // GET /api/v1/quotes/:id/approvals/tier-suggestion (ADR-015 fail-open advisory)
      if (suffix === '/approvals/tier-suggestion' && method === 'GET') {
        return fulfillJson(200, {
          status: 'READY',
          suggestion: {
            value: 'MANAGER',
            confidence: 0.88,
          },
        });
      }
    }

    // Fallback for unrelated background API calls
    return fulfillJson(200, method === 'GET' ? [] : {});
  });

  return {
    quotes,
    ledger,
    makeLine,
    makeQuote,
    seedPricedQuote,
    injectOnce,
    clearFaults,
  };
}

async function waitForTestId(page, testId, timeout = ACTION_TIMEOUT_MS) {
  const locator = page.getByTestId(testId);
  await locator.waitFor({ state: 'visible', timeout });
  return locator;
}

async function waitForEnabled(locator, timeout = ACTION_TIMEOUT_MS) {
  await locator.waitFor({ state: 'visible', timeout });
  const deadline = Date.now() + timeout;
  while (Date.now() < deadline) {
    if (!(await locator.isDisabled())) {
      return;
    }
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  throw new Error(`Timed out waiting for element to become enabled`);
}

async function waitForDisabled(locator, timeout = ACTION_TIMEOUT_MS) {
  await locator.waitFor({ state: 'visible', timeout });
  const deadline = Date.now() + timeout;
  while (Date.now() < deadline) {
    if (await locator.isDisabled()) {
      return;
    }
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  throw new Error(`Timed out waiting for element to become disabled`);
}

async function waitForText(locator, expected, timeout = ACTION_TIMEOUT_MS) {
  await locator.waitFor({ state: 'visible', timeout });
  const deadline = Date.now() + timeout;
  let lastText = '';
  while (Date.now() < deadline) {
    lastText = (await locator.innerText()).trim();
    if (lastText === expected) {
      return lastText;
    }
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  throw new Error(`Timed out waiting for text "${expected}", last saw "${lastText}"`);
}

async function waitForAttribute(locator, name, expected, timeout = ACTION_TIMEOUT_MS) {
  await locator.waitFor({ state: 'visible', timeout });
  const deadline = Date.now() + timeout;
  let lastValue = null;
  while (Date.now() < deadline) {
    lastValue = await locator.getAttribute(name);
    if (lastValue === expected) {
      return lastValue;
    }
    await new Promise((resolve) => setTimeout(resolve, 25));
  }
  throw new Error(
    `Timed out waiting for attribute ${name}="${expected}", last saw ${JSON.stringify(lastValue)}`,
  );
}

async function runMockJourneys(page, baseUrl) {
  const mocks = await installWizardMocks(page, baseUrl);
  const journeys = [];

  async function executeJourney(id, name, fn) {
    mocks.clearFaults();
    const startedAt = Date.now();
    try {
      const detail = await fn();
      journeys.push({
        id,
        name,
        ok: true,
        durationMs: Date.now() - startedAt,
        detail: detail || 'passed',
      });
    } catch (error) {
      journeys.push({
        id,
        name,
        ok: false,
        durationMs: Date.now() - startedAt,
        detail: error instanceof Error ? error.message : String(error),
      });
    }
  }

  // J1: Happy Path (S1 -> S2 product + bundle -> S3 calculate -> S4 submit -> Approval -> Handoff)
  await executeJourney(
    'J1',
    'Happy Path (Context -> Configure -> Price -> Approval -> Accept -> Handoff)',
    async () => {
      const entryUrl = `${baseUrl}/cpq-wizard?source=opportunity&dealId=101&organizationId=55&customerName=Acme%20Corp`;
      await page.goto(entryUrl, { waitUntil: 'domcontentloaded' });

      await waitForTestId(page, 'wizard-empty-context');
      await waitForTestId(page, 'wizard-s1-create-form');
      const summaryText = await page.getByTestId('wizard-entry-summary').innerText();
      assertCondition(
        summaryText.includes('Opportunity #101'),
        `Expected Opportunity context copy, got: ${summaryText}`,
      );
      assertCondition(
        !summaryText.includes('Deal #'),
        `Forbidden "Deal" copy in S1 summary: ${summaryText}`,
      );

      // Fill S1 inline draft quote creation form
      await page.getByTestId('wizard-s1-name-input').fill('Acme Enterprise Platform Quote');
      await page.getByTestId('wizard-s1-customer-input').fill('CUST-ACME-55');
      await page.getByTestId('wizard-s1-currency-input').fill('USD');
      await page.getByTestId('wizard-s1-duration-input').fill('12');

      const createBtn = page.getByTestId('wizard-s1-create-btn');
      await waitForEnabled(createBtn);
      await createBtn.click();

      // URL transitions to /quotes/:id/wizard and mounts S2 Configure
      await page.waitForURL(/\/quotes\/\d+\/wizard/, { timeout: ACTION_TIMEOUT_MS });
      await waitForTestId(page, 'wizard-configure-stage');

      // Add catalog product #10 -> server reloads -> moves to S3 Pricing
      const addProd10 = await waitForTestId(page, 'configure-add-product-10');
      await waitForEnabled(addProd10);
      await addProd10.click();
      await waitForTestId(page, 'wizard-pricing-stage');

      // Navigate back to S2 via step button and add bundle #20
      await page.getByTestId('wizard-step-S2').click();
      await waitForTestId(page, 'wizard-configure-stage');
      const addBundle20 = await waitForTestId(page, 'configure-add-bundle-20');
      await waitForEnabled(addBundle20);
      await addBundle20.click();

      // Returns to S3 Pricing with 2 server lines
      await waitForTestId(page, 'wizard-pricing-stage');
      await waitForText(page.getByTestId('wizard-line-count'), '2');

      // S3: uncalculated quote blocks submit -> recalculate unlocks submit
      const pricingSubmitBtn = page.getByTestId('pricing-submit-btn');
      await waitForDisabled(pricingSubmitBtn);
      const calcBtn = page.getByTestId('pricing-recalculate-btn');
      await waitForEnabled(calcBtn);
      await calcBtn.click();
      await waitForEnabled(pricingSubmitBtn);

      const totalText = await page.getByTestId('pricing-total-amount').innerText();
      assertCondition(
        !totalText.includes('Not calculated') && totalText.includes('$'),
        `Expected calculated currency total, got: ${totalText}`,
      );

      // S4 submits to the inbox. The approval decision happens outside the wizard.
      await pricingSubmitBtn.click();
      await waitForTestId(page, 'approval-pending-panel');
      const quoteId = Number(await page.getByTestId('wizard-quote-id').innerText());
      const pending = mocks.quotes.get(quoteId);
      assertCondition(pending?.status === 'PENDING_APPROVAL', 'Expected a pending approval');
      pending.status = 'APPROVED';
      pending.approvalState = 'APPROVED';
      pending.version += 1;
      pending.updatedAt = nowIso();
      await page.getByTestId('wizard-refresh').click();
      await waitForTestId(page, 'wizard-acknowledge');
      await page.getByTestId('wizard-acknowledge').click();

      await waitForTestId(page, 'approval-ready-panel');
      const sendBtn = page.getByTestId('approval-send-btn');
      await waitForEnabled(sendBtn);
      await sendBtn.click();

      const acceptBtn = page.getByTestId('approval-accept-btn');
      await waitForEnabled(acceptBtn);
      await acceptBtn.click();

      // Terminal Handoff stage assertions
      await waitForTestId(page, 'wizard-terminal-banner');
      const handoffStage = await waitForTestId(page, 'wizard-handoff-stage');
      await waitForTestId(page, 'handoff-capability-limits');
      await waitForTestId(page, 'handoff-non-completion-notice');
      await waitForTestId(page, 'handoff-limit-order-orchestration');
      await waitForTestId(page, 'handoff-limit-subscription-activation');
      await waitForTestId(page, 'handoff-limit-contract-asset-s4-apply');
      await waitForTestId(page, 'handoff-documents-list');

      const docCount = await page.getByTestId('handoff-document-item').count();
      assertCondition(docCount >= 1, `Expected at least 1 read-only document artifact, got ${docCount}`);

      const oppLinkText = (await page.getByTestId('handoff-link-opportunities').innerText()).trim();
      assertCondition(
        oppLinkText.includes('Opportunities') && !oppLinkText.includes('Deals'),
        `Expected Opportunities link text, got: ${oppLinkText}`,
      );

      const handoffText = await handoffStage.innerText();
      assertCondition(
        !/fulfillment complete/i.test(handoffText),
        'Handoff stage must NEVER claim fulfillment complete',
      );
      const forbiddenButtons = await handoffStage
        .locator('button')
        .evaluateAll((buttons) =>
          buttons
            .map((btn) => (btn.textContent || '').trim())
            .filter((txt) => /start fulfillment|create subscription|apply s4|submit order/i.test(txt)),
        );
      assertCondition(
        forbiddenButtons.length === 0,
        `Forbidden downstream kickoff button(s) rendered: ${forbiddenButtons.join(', ')}`,
      );
      assertCondition(
        mocks.ledger.approvalDirectWrites.length === 0,
        `Detected forbidden direct /api/v1/approvals writes: ${JSON.stringify(mocks.ledger.approvalDirectWrites)}`,
      );

      return `Completed S1->S6->Handoff (${docCount} doc, 0 direct approval writes, 0 kickoff buttons)`;
    },
  );

  // J2: Reload & URL-Only Resume (0 localStorage & 0 sessionStorage)
  await executeJourney('J2', 'Reload & URL-Only Resume (Zero Browser Storage)', async () => {
    const seeded = mocks.seedPricedQuote({
      id: 2002,
      version: 2,
      lineItems: [
        mocks.makeLine({ id: 601, uuid: 'line-uuid-601', productExternalId: 'ENT-SEAT-01', listPrice: 1200 }),
        mocks.makeLine({ id: 602, uuid: 'line-uuid-602', productExternalId: 'PREM-SUP-01', listPrice: 300 }),
      ],
    });

    await page.goto(`${baseUrl}/quotes/${seeded.id}/wizard`, { waitUntil: 'domcontentloaded' });
    await waitForTestId(page, 'wizard-pricing-stage');
    await waitForTestId(page, 'pricing-line-row-601');
    await waitForTestId(page, 'pricing-line-row-602');

    // Wipe browser storage and hard-reload URL
    await page.evaluate(() => {
      localStorage.clear();
      sessionStorage.clear();
    });
    await page.reload({ waitUntil: 'domcontentloaded' });

    await waitForTestId(page, 'wizard-pricing-stage');
    const restoredQuoteId = (await page.getByTestId('wizard-quote-id').innerText()).trim();
    const restoredLineCount = (await page.getByTestId('wizard-line-count').innerText()).trim();
    const uuid601 = await page.getByTestId('pricing-line-row-601').getAttribute('data-line-uuid');
    const uuid602 = await page.getByTestId('pricing-line-row-602').getAttribute('data-line-uuid');

    assertCondition(restoredQuoteId === '2002', `Expected quoteId 2002 after reload, got ${restoredQuoteId}`);
    assertCondition(restoredLineCount === '2', `Expected 2 lines after reload, got ${restoredLineCount}`);
    assertCondition(uuid601 === 'line-uuid-601', `Line 601 UUID mismatch: ${uuid601}`);
    assertCondition(uuid602 === 'line-uuid-602', `Line 602 UUID mismatch: ${uuid602}`);

    const storageCounts = await page.evaluate(() => ({
      local: localStorage.length,
      session: sessionStorage.length,
    }));
    assertCondition(
      storageCounts.local === 0 && storageCounts.session === 0,
      `Wizard must not store authoritative state in browser storage: ${JSON.stringify(storageCounts)}`,
    );

    return 'Reload restored quote #2002 & lines 601/602 from server with localStorage=0, sessionStorage=0';
  });

  // J3: Stale Price Refusal + Recalculate
  await executeJourney('J3', 'Stale Price Refusal + Recalculate (DRG-705 Q1)', async () => {
    const seeded = mocks.seedPricedQuote({
      id: 2003,
      version: 3,
      durationInMonths: 12,
      lineItems: [mocks.makeLine({ id: 603, uuid: 'line-uuid-603', listPrice: 1200 })],
    });

    await page.goto(`${baseUrl}/quotes/${seeded.id}/wizard`, { waitUntil: 'domcontentloaded' });
    await waitForTestId(page, 'wizard-pricing-stage');

    const submitBtn = page.getByTestId('pricing-submit-btn');
    await waitForEnabled(submitBtn);

    // Edit commercial duration -> dirty edits immediately block submit
    const durationInput = page.getByTestId('pricing-input-duration');
    await durationInput.fill('24');
    await waitForDisabled(submitBtn);

    // Save commercial terms -> PUT succeeds -> submit MUST remain disabled until recalculate
    const saveTermsBtn = page.getByTestId('pricing-save-terms-btn');
    await waitForEnabled(saveTermsBtn);
    await saveTermsBtn.click();

    await waitForTestId(page, 'pricing-reprice-required-badge');
    await waitForTestId(page, 'pricing-stale-banner');
    await waitForDisabled(submitBtn);

    // Recalculate pricing -> clears needsRepriceAfterEdit -> submit re-enables
    const recalcBtn = page.getByTestId('pricing-recalculate-btn');
    await waitForEnabled(recalcBtn);
    await recalcBtn.click();

    await waitForEnabled(submitBtn);
    await page.getByTestId('pricing-reprice-required-badge').waitFor({
      state: 'detached',
      timeout: ACTION_TIMEOUT_MS,
    });

    return 'Commercial term update blocked submit fail-closed until server recalculate succeeded';
  });

  // J4: HTTP 403 Denied Action
  await executeJourney('J4', 'HTTP 403 Denied Action on Approval', async () => {
    const seeded = mocks.seedPricedQuote({
      id: 2004,
      version: 4,
      status: 'IN_REVIEW',
      approvalState: 'NONE',
      lineItems: [mocks.makeLine({ id: 604, uuid: 'line-uuid-604', listPrice: 1200 })],
    });

    mocks.injectOnce(
      (method, pathname) => method === 'POST' && pathname === `/api/v1/quotes/${seeded.id}/approve`,
      () => ({
        status: 403,
        body: {
          errorCode: 'APPROVAL_FORBIDDEN',
          message: 'Permission denied: approver authority required',
        },
      }),
    );

    await page.goto(`${baseUrl}/quotes/${seeded.id}/wizard`, { waitUntil: 'domcontentloaded' });
    await waitForTestId(page, 'wizard-approval-stage');

    const approveBtn = page.getByTestId('approval-approve-btn');
    await waitForEnabled(approveBtn);
    await approveBtn.click();

    const errorBanner = await waitForTestId(page, 'approval-error-banner');
    const errorText = await errorBanner.innerText();
    assertCondition(
      /permission denied|APPROVAL_FORBIDDEN/i.test(errorText),
      `Expected permission-denied banner text, got: ${errorText}`,
    );

    const statusText = (await page.getByTestId('wizard-quote-status').innerText()).trim();
    assertCondition(
      statusText === 'IN_REVIEW',
      `Expected quote to remain IN_REVIEW after 403, got ${statusText}`,
    );

    return 'HTTP 403 surfaced permission-denied error banner and preserved IN_REVIEW status';
  });

  // J5: HTTP 409 Version Conflict + Reload Recovery
  await executeJourney('J5', 'HTTP 409 Version Conflict + Reload Recovery', async () => {
    const seeded = mocks.seedPricedQuote({
      id: 2005,
      version: 5,
      lineItems: [
        mocks.makeLine({ id: 605, uuid: 'line-uuid-605', listPrice: 1200 }),
        mocks.makeLine({ id: 606, uuid: 'line-uuid-606', listPrice: 300 }),
      ],
    });

    mocks.injectOnce(
      (method, pathname) => method === 'POST' && pathname === `/api/v1/quotes/${seeded.id}/approvals`,
      ({ quotes: quoteMap }) => {
        const current = quoteMap.get(seeded.id);
        if (current) {
          current.version = 6;
          current.updatedAt = nowIso();
        }
        return {
          status: 409,
          body: {
            errorCode: 'QUOTE_VERSION_CONFLICT',
            message: 'Quote version changed concurrently on the server',
          },
        };
      },
    );

    await page.goto(`${baseUrl}/quotes/${seeded.id}/wizard`, { waitUntil: 'domcontentloaded' });
    await waitForTestId(page, 'wizard-pricing-stage');

    const submitBtn = page.getByTestId('pricing-submit-btn');
    await waitForEnabled(submitBtn);
    await submitBtn.click();

    await waitForTestId(page, 'pricing-conflict-banner');
    const refusalText = (await page.getByTestId('pricing-conflict-refusal').innerText()).trim();
    assertCondition(
      refusalText === 'VERSION_CHANGED',
      `Expected VERSION_CHANGED conflict refusal, got: ${refusalText}`,
    );

    // Click Reload quote -> shell calls wizard.resume(2005) -> clears conflict & adopts v6
    const reloadBtn = page.getByTestId('pricing-reload-quote-btn');
    await waitForEnabled(reloadBtn);
    await reloadBtn.click();

    await page.getByTestId('pricing-conflict-banner').waitFor({
      state: 'detached',
      timeout: ACTION_TIMEOUT_MS,
    });
    await waitForText(page.getByTestId('pricing-quote-version'), 'v6');
    await waitForEnabled(submitBtn);
    const uuid605 = await page.getByTestId('pricing-line-row-605').getAttribute('data-line-uuid');
    const uuid606 = await page.getByTestId('pricing-line-row-606').getAttribute('data-line-uuid');
    assertCondition(uuid605 === 'line-uuid-605' && uuid606 === 'line-uuid-606', 'Server line UUIDs lost on conflict reload');

    return 'HTTP 409 displayed VERSION_CHANGED banner and Reload quote restored server v6 + line UUIDs';
  });

  // J6: Keyboard Navigation & 503/Error Recovery
  await executeJourney('J6', 'Keyboard Navigation & 503/Error Recovery', async () => {
    // Part A: Roving-tabindex keyboard nav on S1 (future steps disabled)
    await page.goto(`${baseUrl}/quotes/wizard`, { waitUntil: 'domcontentloaded' });
    const stepS1 = await waitForTestId(page, 'wizard-step-S1');
    const stepS2 = page.getByTestId('wizard-step-S2');
    const stepS6 = page.getByTestId('wizard-step-S6');

    await stepS1.focus();
    await waitForAttribute(stepS1, 'tabindex', '0');

    await page.keyboard.press('ArrowRight');
    await waitForAttribute(stepS2, 'tabindex', '0');
    await waitForAttribute(stepS1, 'tabindex', '-1');
    assertCondition(
      (await stepS2.getAttribute('aria-disabled')) === 'true',
      'ArrowRight should keep future step S2 aria-disabled="true"',
    );
    const activeAfterRight = await page.evaluate(() => document.activeElement?.getAttribute('data-testid'));
    assertCondition(activeAfterRight === 'wizard-step-S2', `Expected focus on S2, got ${activeAfterRight}`);

    await page.keyboard.press('End');
    await waitForAttribute(stepS6, 'tabindex', '0');
    assertCondition(
      (await stepS6.getAttribute('aria-disabled')) === 'true',
      'End should keep future step S6 aria-disabled="true"',
    );
    const activeAfterEnd = await page.evaluate(() => document.activeElement?.getAttribute('data-testid'));
    assertCondition(activeAfterEnd === 'wizard-step-S6', `Expected focus on S6, got ${activeAfterEnd}`);

    await page.keyboard.press('Home');
    await waitForAttribute(stepS1, 'tabindex', '0');
    const activeAfterHome = await page.evaluate(() => document.activeElement?.getAttribute('data-testid'));
    assertCondition(activeAfterHome === 'wizard-step-S1', `Expected focus on S1, got ${activeAfterHome}`);

    await page.keyboard.press('ArrowLeft');
    await waitForAttribute(stepS6, 'tabindex', '0');
    const activeAfterLeft = await page.evaluate(() => document.activeElement?.getAttribute('data-testid'));
    assertCondition(activeAfterLeft === 'wizard-step-S6', `Expected focus wrapped to S6, got ${activeAfterLeft}`);

    // Clicking aria-disabled S2 must NOT bypass refusal and must show navigation notice
    await stepS2.click({ force: true });
    await waitForTestId(page, 'wizard-nav-notice');
    await waitForTestId(page, 'wizard-empty-context');

    // Part B: 503 quote read -> wizard-unavailable -> wizard-retry recovery
    const quote503 = mocks.seedPricedQuote({
      id: 2006,
      version: 1,
      lineItems: [mocks.makeLine({ id: 607, uuid: 'line-uuid-607', listPrice: 1200 })],
    });
    mocks.injectOnce(
      (method, pathname) => method === 'GET' && pathname === `/api/v1/quotes/${quote503.id}`,
      () => ({
        status: 503,
        body: { errorCode: 'QUOTE_SERVICE_UNAVAILABLE', message: 'Quote service temporarily unavailable' },
      }),
    );

    await page.goto(`${baseUrl}/quotes/${quote503.id}/wizard`, { waitUntil: 'domcontentloaded' });
    await waitForTestId(page, 'wizard-unavailable');
    await page.getByTestId('wizard-retry').click();
    await waitForTestId(page, 'wizard-pricing-stage');
    assertCondition((await page.getByTestId('wizard-unavailable').count()) === 0, 'wizard-unavailable did not clear on retry');

    // Part C: 503 documents read on Handoff -> handoff-documents-error -> handoff-documents-retry recovery
    const accepted503 = mocks.seedPricedQuote({
      id: 2007,
      version: 7,
      status: 'ACCEPTED',
      approvalState: 'APPROVED',
      lineItems: [mocks.makeLine({ id: 608, uuid: 'line-uuid-608', listPrice: 1200 })],
    });
    mocks.injectOnce(
      (method, pathname) => method === 'GET' && pathname === `/api/v1/quotes/${accepted503.id}/documents`,
      () => ({
        status: 503,
        body: { errorCode: 'DOCUMENT_SERVICE_UNAVAILABLE', message: 'Document service offline' },
      }),
    );

    await page.goto(`${baseUrl}/quotes/${accepted503.id}/wizard`, { waitUntil: 'domcontentloaded' });
    await waitForTestId(page, 'wizard-handoff-stage');
    await waitForTestId(page, 'handoff-documents-error');
    await page.getByTestId('handoff-documents-retry').click();
    await waitForTestId(page, 'handoff-documents-list');
    assertCondition(
      (await page.getByTestId('handoff-documents-error').count()) === 0,
      'handoff-documents-error did not clear on retry',
    );

    return 'Keyboard roving-tabindex (ArrowRight/End/Home/ArrowLeft) + quote 503 retry + documents 503 retry passed';
  });

  const passed = journeys.filter((j) => j.ok).length;
  const failed = journeys.length - passed;

  return {
    proofMode: PROOF_MODES.mock,
    baseUrl,
    journeys,
    approvalDirectCallsCount: mocks.ledger.approvalDirectCalls.length,
    approvalDirectWritesCount: mocks.ledger.approvalDirectWrites.length,
    totalMockedApiRequests: mocks.ledger.requests.length,
    passed,
    failed,
  };
}

/**
 * Live-service proof mode (`--mode=live`).
 * Installs ZERO page.route mocks and FAILS CLOSED when the gateway or quote-service
 * is unreachable, returns 503/502/504/401/non-2xx, returns HTML fallback, or returns
 * an empty list (never counts empty lists or 503 fallbacks as live success).
 */
async function runLiveMode(baseUrl) {
  const probeUrl = `${baseUrl}/api/v1/quotes?page=0&size=1`;
  const startedAt = Date.now();
  const failClosed = (detail, extra = {}) => ({
    proofMode: PROOF_MODES.live,
    baseUrl,
    liveStackAvailable: false,
    probeUrl,
    ...extra,
    journeys: [
      {
        id: 'LIVE-PROBE',
        name: 'Live Gateway & Quote-Service Readiness Probe (Fail-Closed)',
        ok: false,
        durationMs: Date.now() - startedAt,
        detail,
      },
    ],
    approvalDirectWritesCount: 0,
    passed: 0,
    failed: 1,
  });

  let response;
  try {
    response = await fetch(probeUrl, {
      method: 'GET',
      headers: { Accept: 'application/json' },
      signal: AbortSignal.timeout(10000),
    });
  } catch (error) {
    return failClosed(
      `Live stack unreachable (network error): ${error instanceof Error ? error.message : String(error)}`,
      { probeStatus: 0 },
    );
  }

  const status = response.status;
  if (status === 503 || status === 502 || status === 504 || status === 401 || status < 200 || status >= 300) {
    return failClosed(
      `Live quote-service/gateway probe failed closed with HTTP ${status} (503/502/504/401/non-2xx never pass live proof)`,
      { probeStatus: status },
    );
  }

  const contentType = response.headers.get('content-type') || '';
  if (!contentType.toLowerCase().includes('application/json')) {
    return failClosed(
      `Live probe returned non-JSON content-type "${contentType}" (likely SPA fallback while backend is down)`,
      { probeStatus: status },
    );
  }

  let payload;
  try {
    payload = await response.json();
  } catch (error) {
    return failClosed(
      `Live probe returned invalid JSON: ${error instanceof Error ? error.message : String(error)}`,
      { probeStatus: status },
    );
  }

  // Unwrap optional { success, data } envelope
  if (payload && typeof payload === 'object' && payload.success === false) {
    return failClosed(
      `Live probe returned API error envelope: ${payload.message || payload.errorCode || 'success=false'}`,
      { probeStatus: status },
    );
  }
  const unwrapped =
    payload && typeof payload === 'object' && 'data' in payload && payload.data !== undefined
      ? payload.data
      : payload;
  const rows = Array.isArray(unwrapped)
    ? unwrapped
    : Array.isArray(unwrapped?.content)
      ? unwrapped.content
      : [];

  if (rows.length === 0) {
    return failClosed(
      'Live probe returned an empty quote list (0 records) — failing closed per DEC-011 Gate 5 (empty lists never count as live proof)',
      { probeStatus: status },
    );
  }

  const sampleQuote = rows[0];
  if (!sampleQuote || typeof sampleQuote.id !== 'number') {
    return failClosed('Live probe returned quote record without numeric server id', { probeStatus: status });
  }

  // Unmocked Playwright verification against the real live quote
  const { browser, page } = await launch();
  const approvalDirectWrites = [];
  page.on('request', (req) => {
    try {
      const { pathname } = new URL(req.url());
      if (/^\/api\/v1\/approvals(\/|$)/.test(pathname) && req.method().toUpperCase() !== 'GET') {
        approvalDirectWrites.push({ method: req.method(), pathname });
      }
    } catch {
      // Ignore non-HTTP URLs
    }
  });

  const journeys = [
    {
      id: 'LIVE-PROBE',
      name: 'Live Gateway & Quote-Service Readiness Probe (Fail-Closed)',
      ok: true,
      durationMs: Date.now() - startedAt,
      detail: `HTTP ${status} with ${rows.length} live quote(s); sample quote #${sampleQuote.id}`,
    },
  ];

  const liveNavStart = Date.now();
  try {
    await page.goto(`${baseUrl}/quotes/${sampleQuote.id}/wizard`, { waitUntil: 'domcontentloaded' });
    await waitForTestId(page, 'quote-wizard-shell');
    await page.getByTestId('wizard-loading').waitFor({ state: 'detached', timeout: ACTION_TIMEOUT_MS }).catch(() => {});

    const unavailableCount = await page.getByTestId('wizard-unavailable').count();
    const errorCount = await page.getByTestId('wizard-error').count();
    assertCondition(unavailableCount === 0, 'Live wizard rendered wizard-unavailable');
    assertCondition(errorCount === 0, 'Live wizard rendered wizard-error');

    const storageCounts = await page.evaluate(() => ({
      local: localStorage.length,
      session: sessionStorage.length,
    }));
    assertCondition(
      storageCounts.local === 0 && storageCounts.session === 0,
      `Live wizard wrote browser storage: ${JSON.stringify(storageCounts)}`,
    );
    assertCondition(
      approvalDirectWrites.length === 0,
      `Live wizard sent direct approval writes: ${JSON.stringify(approvalDirectWrites)}`,
    );

    journeys.push({
      id: 'LIVE-RESUME',
      name: 'Live Unmocked Wizard Resume & Shell Integrity',
      ok: true,
      durationMs: Date.now() - liveNavStart,
      detail: `Rendered live quote #${sampleQuote.id} without mocks, errors, or browser storage`,
    });
  } catch (error) {
    journeys.push({
      id: 'LIVE-RESUME',
      name: 'Live Unmocked Wizard Resume & Shell Integrity',
      ok: false,
      durationMs: Date.now() - liveNavStart,
      detail: error instanceof Error ? error.message : String(error),
    });
  } finally {
    await browser.close();
  }

  const passed = journeys.filter((j) => j.ok).length;
  const failed = journeys.length - passed;
  return {
    proofMode: PROOF_MODES.live,
    baseUrl,
    liveStackAvailable: true,
    probeUrl,
    probeStatus: status,
    journeys,
    approvalDirectWritesCount: approvalDirectWrites.length,
    passed,
    failed,
  };
}

function printSummary(summary) {
  console.log(`\n=== CPQ Quote Wizard Acceptance (${summary.proofMode}) ===`);
  console.log(`Base URL: ${summary.baseUrl}`);
  if ('liveStackAvailable' in summary) {
    console.log(`Live Stack Available: ${summary.liveStackAvailable}`);
  }
  for (const j of summary.journeys) {
    const tag = j.ok ? 'PASS' : 'FAIL';
    console.log(`[${tag}] ${j.id} — ${j.name} (${j.durationMs}ms): ${j.detail}`);
  }
  console.log(
    `Totals: ${summary.passed} passed, ${summary.failed} failed | direct /api/v1/approvals writes: ${summary.approvalDirectWritesCount}`,
  );
  console.log('--- JSON_SUMMARY_BEGIN ---');
  console.log(JSON.stringify(summary, null, 2));
  console.log('--- JSON_SUMMARY_END ---');
}

async function main() {
  let config;
  try {
    config = parseCliArgs(process.argv.slice(2));
  } catch (error) {
    console.error(error instanceof Error ? error.message : String(error));
    process.exit(1);
  }

  if (config.help) {
    printHelp();
    process.exit(0);
  }

  let summary;
  if (config.mode === 'live') {
    summary = await runLiveMode(config.baseUrl);
  } else {
    const { browser, page } = await launch();
    try {
      summary = await runMockJourneys(page, config.baseUrl);
    } finally {
      await browser.close();
    }
  }

  printSummary(summary);
  const allOk = summary.failed === 0 && summary.approvalDirectWritesCount === 0;
  process.exit(allOk ? 0 : 1);
}

const isMain =
  process.argv[1] && pathToFileURL(process.argv[1]).href === import.meta.url;
if (isMain) {
  main().catch((error) => {
    console.error('Fatal error running uat-cpq-wizard.mjs:', error);
    process.exit(1);
  });
}
