/**
 * Deterministic mock backend + static server for the visual-regression gate.
 *
 * Serves a built Angular app directory (SPA fallback to index.html) and answers
 * /api/* with fixed data wrapped in the backend's ApiResponse envelope
 * ({ success, message, data, pagination?, timestamp }), which the app's
 * apiResponseInterceptor unwraps. Every value is fixed (ids, uuids, timestamps), so
 * the same build renders the same pixels on every run.
 *
 *   node e2e/visual/mock-api.mjs [--port 4300] [--dist dist/apps/crm/browser]
 *   (positional form also accepted: node e2e/visual/mock-api.mjs <distDir> <port>)
 *
 * Imported by visual.mjs via startMockServer(); not wired into any runtime code.
 */
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
export const DEFAULT_DIST = path.resolve(HERE, '../../dist/apps/crm/browser');
export const DEFAULT_PORT = 4300;

/** Fixed clock for every timestamp the mock emits (and the browser clock in visual.mjs). */
export const FIXED_NOW = '2026-11-20T15:00:00.000Z';
const CREATED = '2026-10-01T09:30:00.000Z';

/** Deterministic RFC 4122-shaped uuid: kind nibble + index, e.g. 00000000-0000-4000-8001-000000000003. */
const uuid = (kind, i) => `00000000-0000-4000-80${String(kind).padStart(2, '0')}-${String(i).padStart(12, '0')}`;

const ORG_NAMES = ['Acme Corp', 'Globex', 'Initech', 'Umbrella Health', 'Stark Industries', 'Wayne Enterprises'];
const INDUSTRIES = ['Technology', 'Manufacturing', 'Software', 'Healthcare', 'Energy', 'Finance'];
const ORG_TYPES = ['CUSTOMER', 'PROSPECT', 'CUSTOMER', 'PARTNER', 'CUSTOMER', 'VENDOR'];
const CITIES = [['Chicago', 'IL'], ['Austin', 'TX'], ['Denver', 'CO'], ['Boston', 'MA'], ['Seattle', 'WA'], ['Atlanta', 'GA']];

export const organizations = ORG_NAMES.map((name, i) => ({
  id: i + 1,
  uuid: uuid(1, i + 1),
  name,
  industry: INDUSTRIES[i],
  type: ORG_TYPES[i],
  website: `https://www.${name.toLowerCase().replace(/[^a-z]+/g, '')}.example.com`,
  websiteDomain: `${name.toLowerCase().replace(/[^a-z]+/g, '')}.example.com`,
  phone: `+1 312 555 01${i}${i}`,
  addressLine1: `${100 + i * 10} Main Street`,
  city: CITIES[i][0],
  state: CITIES[i][1],
  postalCode: `6060${i}`,
  country: 'US',
  annualRevenue: 1_000_000 * (i + 2),
  employeeCount: 100 * (i + 1),
  territory: i % 2 === 0 ? 'North America East' : 'North America West',
  ownerId: 'user-1',
  contactCount: 1,
  description: `${name} is a sample account used by the visual-regression gate.`,
  createdAt: CREATED,
  updatedAt: FIXED_NOW,
  createdBy: 'seed',
  updatedBy: 'seed',
  version: 1,
}));

const CONTACT_NAMES = ['John Smith', 'Jane Doe', 'Ravi Patel', 'Ana Lopez', 'Wei Chen', 'Sam Lee'];
const TITLES = ['VP Sales', 'CTO', 'Procurement Lead', 'CFO', 'Engineering Manager', 'Director of Operations'];

export const contacts = CONTACT_NAMES.map((fullName, i) => {
  const [firstName, lastName] = fullName.split(' ');
  return {
    id: i + 1,
    uuid: uuid(2, i + 1),
    firstName,
    lastName,
    fullName,
    email: `${firstName}.${lastName}@example.com`.toLowerCase(),
    phone: `+1 312 555 02${i}${i}`,
    mobile: `+1 312 555 03${i}${i}`,
    jobTitle: TITLES[i],
    department: i % 2 === 0 ? 'Sales' : 'Operations',
    organizationId: i + 1,
    organizationName: organizations[i].name,
    city: CITIES[i][0],
    state: CITIES[i][1],
    country: 'US',
    primary: i === 0,
    status: 'ACTIVE',
    ownerId: 'user-1',
    createdAt: CREATED,
    updatedAt: FIXED_NOW,
    version: 1,
  };
});

const LEAD_STATUSES = ['NEW', 'CONTACTED', 'QUALIFIED', 'UNQUALIFIED', 'CONVERTED', 'LOST'];
const PRIORITIES = ['LOW', 'MEDIUM', 'HIGH', 'URGENT', 'MEDIUM', 'LOW'];
const SOURCES = ['WEBSITE', 'REFERRAL', 'TRADE_SHOW', 'EMAIL_CAMPAIGN', 'WEBSITE', 'PARTNER'];

export const leads = LEAD_STATUSES.map((status, i) => ({
  id: i + 1,
  uuid: uuid(3, i + 1),
  title: `${organizations[i].name} expansion`,
  contactId: i + 1,
  contactName: contacts[i].fullName,
  organizationId: i + 1,
  organizationName: organizations[i].name,
  status,
  source: SOURCES[i],
  estimatedValue: 25_000 * (i + 1),
  currency: 'USD',
  score: 40 + i * 10,
  priority: PRIORITIES[i],
  ownerId: 'user-1',
  campaign: 'Q4 Outreach',
  nextAction: 'Follow up call',
  nextActionDate: '2026-12-10',
  description: 'Sample lead for visual regression screenshots.',
  // Lead 1 carries a Jev score advisory so the visual gate covers the inline chip and decision actions.
  ...(i === 0 ? {
    scoreSuggestion: {
      value: '3', confidence: 0.74, probabilities: { 0: 0.02, 1: 0.04, 2: 0.08, 3: 0.74, 4: 0.12 },
      rubricVersion: 'lead-score-v1', model: 'typesafe/jev-1.13', advisory: true, computedAt: FIXED_NOW,
    },
  } : {}),
  ...(status === 'LOST' ? { lostReason: 'Budget', lostAt: FIXED_NOW } : {}),
  ...(status === 'CONVERTED' ? { convertedAt: FIXED_NOW, convertedDealId: 5 } : {}),
  createdAt: CREATED,
  updatedAt: FIXED_NOW,
  version: 1,
}));

const DEAL_STAGES = ['PROSPECTING', 'QUALIFICATION', 'NEEDS_ANALYSIS', 'PROPOSAL', 'NEGOTIATION', 'WON'];
const DEAL_TYPES = ['NEW_BUSINESS', 'UPSELL', 'NEW_BUSINESS', 'RENEWAL', 'CROSS_SELL', 'NEW_BUSINESS'];

export const deals = DEAL_STAGES.map((stage, i) => {
  const amount = 50_000 * (i + 1);
  const probability = stage === 'WON' ? 100 : 10 + i * 15;
  return {
    id: i + 1,
    uuid: uuid(4, i + 1),
    name: `${organizations[i].name} platform deal`,
    organizationId: i + 1,
    organizationName: organizations[i].name,
    primaryContactId: i + 1,
    primaryContactName: contacts[i].fullName,
    stage,
    amount,
    currency: 'USD',
    baseAmount: amount,
    baseCurrency: 'USD',
    baseWeightedAmount: (amount * probability) / 100,
    weightedAmount: (amount * probability) / 100,
    probability,
    expectedCloseDate: '2026-12-31',
    termMonths: 12,
    type: DEAL_TYPES[i],
    ownerId: 'user-1',
    nextStep: 'Send proposal',
    nextStepDate: '2026-12-05',
    ...(stage === 'WON' ? { wonAt: FIXED_NOW, actualCloseDate: '2026-11-15' } : {}),
    createdAt: CREATED,
    updatedAt: FIXED_NOW,
    version: 1,
  };
});

const QUOTE_STATUSES = ['DRAFT', 'IN_REVIEW', 'PENDING_APPROVAL', 'APPROVED', 'SENT', 'ACCEPTED'];

const lineItems = (quoteId) => [
  ['Platform License', 'SUBSCRIPTION', 10, 1200],
  ['Implementation Services', 'SERVICE', 1, 15000],
  ['Premium Support', 'SUBSCRIPTION', 10, 300],
].map(([productName, lineItemType, quantity, listPrice], j) => ({
  id: quoteId * 10 + j + 1,
  uuid: uuid(6, quoteId * 10 + j + 1),
  productExternalId: `PROD-${j + 1}`,
  productName,
  productType: lineItemType,
  lineItemType,
  quantity,
  unitOfMeasure: 'EACH',
  listPrice,
  unitPrice: listPrice,
  discountRate: 0,
  discountAmount: 0,
  netPrice: listPrice,
  extendedAmount: listPrice * quantity,
  billingFrequency: lineItemType === 'SERVICE' ? 'ONE_TIME' : 'ANNUAL',
  sortOrder: j + 1,
  createdAt: CREATED,
  updatedAt: FIXED_NOW,
  version: 1,
}));

export const quotes = QUOTE_STATUSES.map((status, i) => {
  const items = lineItems(i + 1);
  const subtotal = items.reduce((s, l) => s + l.extendedAmount, 0);
  return {
    id: i + 1,
    uuid: uuid(5, i + 1),
    quoteNumber: `Q-2026-${String(i + 1).padStart(4, '0')}`,
    name: `${organizations[i].name} quote`,
    description: 'Sample quote for visual regression screenshots.',
    customerExternalId: organizations[i].uuid,
    dealExternalId: deals[i].uuid,
    primary: true,
    status,
    dealType: 'NEW',
    subscriptionType: 'TERMED',
    currency: 'USD',
    region: 'US',
    durationInMonths: 12,
    startDate: '2027-01-01',
    endDate: '2027-12-31',
    validUntil: '2026-12-31',
    subtotal,
    totalDiscount: 0,
    totalTax: 0,
    totalAmount: subtotal,
    arr: subtotal - 15000,
    tcv: subtotal,
    acv: subtotal,
    approvalState: status === 'PENDING_APPROVAL' ? 'PENDING' : status === 'DRAFT' || status === 'IN_REVIEW' ? 'NONE' : 'APPROVED',
    lineItems: items,
    createdAt: CREATED,
    updatedAt: FIXED_NOW,
    createdBy: 'seed',
    updatedBy: 'seed',
    version: 1,
  };
});

/** Successful single-object envelope. */
export const one = (data, message = 'OK') => ({ success: true, message, data, timestamp: FIXED_NOW });

/** Successful paged envelope; honours page/size so "size=5" dashboards get 5 rows. */
export function page(rows, query = new URLSearchParams()) {
  const size = clampInt(query.get('size'), 20, 1, 1000);
  const pageNo = clampInt(query.get('page'), 0, 0, 10_000);
  const totalPages = Math.max(1, Math.ceil(rows.length / size));
  const data = rows.slice(pageNo * size, pageNo * size + size);
  return {
    success: true,
    message: 'OK',
    data,
    pagination: {
      page: pageNo,
      size,
      totalElements: rows.length,
      totalPages,
      hasNext: pageNo + 1 < totalPages,
      hasPrevious: pageNo > 0,
    },
    timestamp: FIXED_NOW,
  };
}

/** Error envelope (the interceptor turns success:false into an ApiError). */
export const fail = (message, errorCode = 'NOT_FOUND') => ({
  success: false,
  message,
  errorCode,
  traceId: 'visual-gate',
  timestamp: FIXED_NOW,
});

function clampInt(raw, fallback, min, max) {
  const n = Number.parseInt(raw ?? '', 10);
  return Number.isFinite(n) ? Math.min(max, Math.max(min, n)) : fallback;
}

function byId(rows, id) {
  return rows.find((r) => r.id === Number(id));
}

function filterBy(rows, query, keys) {
  return rows.filter((r) => keys.every((k) => !query.get(k) || String(r[k]) === query.get(k)));
}

function pipelineSummary() {
  return ['PROSPECTING', 'QUALIFICATION', 'NEEDS_ANALYSIS', 'PROPOSAL', 'NEGOTIATION', 'WON', 'LOST'].map((stage) => {
    const inStage = deals.filter((d) => d.stage === stage);
    return {
      stage,
      count: inStage.length,
      totalAmount: inStage.reduce((s, d) => s + d.amount, 0),
      weightedAmount: inStage.reduce((s, d) => s + d.weightedAmount, 0),
      baseCurrency: 'USD',
      unconvertedCount: 0,
    };
  });
}

/**
 * Resolve one API request to { status, body }. Pure: no I/O, so it is unit-testable.
 * @param {string} method
 * @param {string} pathname
 * @param {URLSearchParams} [query]
 */
export function handleApi(method, pathname, query = new URLSearchParams()) {
  const p = pathname.replace(/\/+$/, '');
  let m;
  if (p === '/api/v1/csrf') return { status: 200, body: one(null) };
  if (method !== 'GET') {
    // The gate only renders read-only screens; refuse writes deterministically.
    return { status: 405, body: fail(`Mock API is read-only (${method} ${p})`, 'METHOD_NOT_ALLOWED') };
  }

  const detail = (rows, label) => {
    const row = byId(rows, m[1]);
    return row ? { status: 200, body: one(row) } : { status: 404, body: fail(`${label} ${m[1]} not found`) };
  };

  // Leads
  if (p === '/api/v1/leads/stats') {
    return { status: 200, body: one(Object.fromEntries(LEAD_STATUSES.map((s) => [s, leads.filter((l) => l.status === s).length]))) };
  }
  if ((m = p.match(/^\/api\/v1\/leads\/(\d+)$/))) return detail(leads, 'Lead');
  if (/^\/api\/v1\/leads(\/search)?$/.test(p)) return { status: 200, body: page(filterBy(leads, query, ['status', 'organizationId']), query) };

  // Deals
  if (p === '/api/v1/deals/pipeline') return { status: 200, body: one(pipelineSummary()) };
  if (p === '/api/v1/deals/analytics/readiness') {
    return { status: 200, body: one({
      targetType: 'DEAL', horizon: 'CURRENT_QUARTER', readinessLabel: 'Qualification Readiness',
      calibratedOutcomeModelApproved: false, forecastProbabilityUnchanged: true,
      contributingFacts: [], missingItems: [], assessments: [],
    }) };
  }
  if ((m = p.match(/^\/api\/v1\/deals\/(\d+)$/))) return detail(deals, 'Deal');
  if (/^\/api\/v1\/deals(\/search)?$/.test(p)) return { status: 200, body: page(filterBy(deals, query, ['stage', 'organizationId']), query) };

  // Organizations
  if ((m = p.match(/^\/api\/v1\/organizations\/(\d+)\/contacts$/))) {
    return { status: 200, body: page(contacts.filter((c) => c.organizationId === Number(m[1])), query) };
  }
  if ((m = p.match(/^\/api\/v1\/organizations\/(\d+)\/hierarchy$/))) {
    const org = byId(organizations, m[1]);
    if (!org) return { status: 404, body: fail(`Organization ${m[1]} not found`) };
    return { status: 200, body: one({ parent: null, ancestors: [], children: [] }) };
  }
  if ((m = p.match(/^\/api\/v1\/organizations\/(\d+)$/))) return detail(organizations, 'Organization');
  if (/^\/api\/v1\/organizations(\/search)?$/.test(p)) return { status: 200, body: page(filterBy(organizations, query, ['industry', 'territory']), query) };

  // Contacts
  if ((m = p.match(/^\/api\/v1\/contacts\/(\d+)$/))) return detail(contacts, 'Contact');
  if (/^\/api\/v1\/contacts(\/search)?$/.test(p)) return { status: 200, body: page(filterBy(contacts, query, ['organizationId']), query) };

  // Quotes / approvals
  if (p === '/api/v1/quotes/approvals/inbox') return { status: 200, body: one([]) };
  if (/^\/api\/v1\/(quotes\/)?approvals(\/pending)?$/.test(p)) return { status: 200, body: one([]) };
  if ((m = p.match(/^\/api\/v1\/quotes\/(\d+)\/line-items$/))) {
    const q = byId(quotes, m[1]);
    return q ? { status: 200, body: one(q.lineItems) } : { status: 404, body: fail(`Quote ${m[1]} not found`) };
  }
  if ((m = p.match(/^\/api\/v1\/quotes\/(\d+)\/documents$/))) return { status: 200, body: one([]) };
  if ((m = p.match(/^\/api\/v1\/quotes\/(\d+)\/approvals\/tier-suggestion$/))) return { status: 404, body: fail('No suggestion') };
  if ((m = p.match(/^\/api\/v1\/quotes\/(\d+)$/))) return detail(quotes, 'Quote');
  if (p === '/api/v1/quotes') return { status: 200, body: page(filterBy(quotes, query, ['status', 'dealType', 'customerExternalId']), query) };

  // Contracts / subscriptions / assets: empty is enough for the gate's screens.
  if (/^\/api\/v1\/(subscriptions|contracts)$/.test(p)) return { status: 200, body: page([], query) };
  if (p === '/api/v1/assets') return { status: 200, body: one([]) };

  return { status: 404, body: fail(`No mock for GET ${p}`), unmatched: true };
}

const TYPES = {
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.html': 'text/html; charset=utf-8',
  '.json': 'application/json',
  '.map': 'application/json',
  '.ico': 'image/x-icon',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.woff': 'font/woff',
  '.woff2': 'font/woff2',
  '.txt': 'text/plain; charset=utf-8',
};

/**
 * Start the server.
 * @param {{dist?:string, port?:number, host?:string, log?:(msg:string)=>void}} [options]
 * @returns {Promise<{server:http.Server, url:string, unmatched:Set<string>, close:()=>Promise<void>}>}
 */
export function startMockServer({ dist = DEFAULT_DIST, port = DEFAULT_PORT, host = '127.0.0.1', log = () => undefined } = {}) {
  const root = path.resolve(dist);
  const indexHtml = path.join(root, 'index.html');
  if (!fs.existsSync(indexHtml)) {
    return Promise.reject(new Error(`No index.html in ${root}. Build first: npm run visual:build`));
  }
  const unmatched = new Set();
  const server = http.createServer((req, res) => {
    const url = new URL(req.url, 'http://mock.local');
    if (url.pathname === '/api' || url.pathname.startsWith('/api/')) {
      const { status, body, unmatched: miss } = handleApi(req.method ?? 'GET', url.pathname, url.searchParams);
      if (miss) {
        unmatched.add(`${req.method} ${url.pathname}`);
        log(`mock-api: unmatched ${req.method} ${url.pathname}`);
      }
      // Drain any request body before answering.
      req.resume();
      res.writeHead(status, { 'content-type': 'application/json', 'cache-control': 'no-store' });
      res.end(JSON.stringify(body));
      return;
    }
    let file = path.join(root, decodeURIComponent(url.pathname));
    // Never serve outside the dist root; unknown paths fall back to the SPA shell.
    if (!file.startsWith(root + path.sep) || !fs.existsSync(file) || fs.statSync(file).isDirectory()) file = indexHtml;
    res.writeHead(200, {
      'content-type': TYPES[path.extname(file)] || 'application/octet-stream',
      'cache-control': 'no-store',
    });
    fs.createReadStream(file).pipe(res);
  });
  return new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(port, host, () => {
      const actualPort = server.address().port;
      resolve({
        server,
        url: `http://${host}:${actualPort}`,
        unmatched,
        close: () => new Promise((r) => server.close(() => r())),
      });
    });
  });
}

function parseCli(argv) {
  const opts = { dist: DEFAULT_DIST, port: DEFAULT_PORT };
  const positional = [];
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    if (a === '--port') opts.port = Number(argv[++i]);
    else if (a.startsWith('--port=')) opts.port = Number(a.slice(7));
    else if (a === '--dist') opts.dist = argv[++i];
    else if (a.startsWith('--dist=')) opts.dist = a.slice(7);
    else positional.push(a);
  }
  if (positional[0]) opts.dist = positional[0];
  if (positional[1]) opts.port = Number(positional[1]);
  if (!Number.isInteger(opts.port) || opts.port < 0 || opts.port > 65535) throw new Error(`Invalid port: ${opts.port}`);
  return opts;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const opts = parseCli(process.argv.slice(2));
  startMockServer({ ...opts, log: console.log })
    .then(({ url }) => console.log(`mock-api: serving ${path.resolve(opts.dist)} at ${url}`))
    .catch((err) => {
      console.error(err.message);
      process.exit(1);
    });
}
