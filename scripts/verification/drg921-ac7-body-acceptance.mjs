/**
 * DRG-921 AC-7 body-assertion acceptance: 42-case status + body matrix + H1/H2 synthetic DRG-656 checks.
 * Isolated stack at c2a8274b: Synthetic JWT (28999) → Gateway (28080) → CAM (28087).
 * Own PostgreSQL 16 / Redis 8. No shared services, no Kafka consumer joins, no Entra login.
 *
 * Run:        node scripts/verification/drg921-ac7-body-acceptance.mjs
 * Print plan: node scripts/verification/drg921-ac7-body-acceptance.mjs --print-plan
 * H1/H2 only: node scripts/verification/drg921-ac7-body-acceptance.mjs --hypotheses
 */
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { createHash, generateKeyPairSync, randomBytes, sign } from 'node:crypto';
import { spawn, execSync } from 'node:child_process';
import { mkdir, readFile, writeFile, rm } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const EXPECTED_HEAD = 'c2a8274bf64ef81607a0bb3df3b0944366cc7922';
const root = path.resolve(fileURLToPath(new URL('../..', import.meta.url)));
const artifacts = path.join(root, '.acceptance-artifacts', 'drg921-body');
const sourceHead = execSync('git rev-parse HEAD', { cwd: root, encoding: 'utf8' }).trim();

if (sourceHead !== EXPECTED_HEAD) {
  throw new Error(`HEAD guard: expected ${EXPECTED_HEAD}, got ${sourceHead}. Wrong worktree?`);
}
const gitStatusRaw = execSync('git status --porcelain', { cwd: root, encoding: 'utf8' }).trim();
const gitStatus = gitStatusRaw.split('\n').filter(l => l && !l.includes('drg921-ac7-body-acceptance.mjs') && !l.includes('docker-compose.drg921body.yml') && !l.includes('.acceptance-artifacts/')).join('\n').trim();
if (gitStatus) {
  throw new Error(`Worktree is dirty — expected clean c2a8274b checkout (excluding own script):\n${gitStatus}`);
}

const PRINT_PLAN = process.argv.includes('--print-plan');
const HYPOTHESES_ONLY = process.argv.includes('--hypotheses');

// --- Synthetic JWT issuer (per-run RSA-2048) ---
const issuerUrl = 'http://127.0.0.1:28999/drg921body/v2.0';
const audience = 'api://opencrm-api';
const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const jwk = { ...publicKey.export({ format: 'jwk' }), kid: `drg921body-${Date.now()}`, use: 'sig', alg: 'RS256' };

let fixtureJwksReads = 0;
const issuerServer = createServer((req, res) => {
  res.setHeader('Content-Type', 'application/json');
  if (req.url === '/jwks' && req.method === 'GET') {
    fixtureJwksReads++;
    res.end(JSON.stringify({ keys: [jwk] }));
    return;
  }
  if (req.url === '/drg921body/v2.0/.well-known/openid-configuration' && req.method === 'GET') {
    res.end(JSON.stringify({
      issuer: issuerUrl,
      jwks_uri: 'http://127.0.0.1:28999/jwks',
      token_endpoint: 'http://127.0.0.1:28999/token',
    }));
    return;
  }
  res.statusCode = 404;
  res.end('{}');
});

function jwt(claims = {}) {
  const now = Math.floor(Date.now() / 1000);
  const parts = [
    Buffer.from(JSON.stringify({ alg: 'RS256', typ: 'JWT', kid: jwk.kid })).toString('base64url'),
    Buffer.from(JSON.stringify({
      iss: issuerUrl, aud: audience, iat: now, nbf: now - 5, exp: now + 3600, ...claims,
    })).toString('base64url'),
  ];
  return `${parts.join('.')}.${sign('RSA-SHA256', Buffer.from(parts.join('.')), privateKey).toString('base64url')}`;
}

// --- Fixture callers (6) ---
const tenantA = '11111111-1111-4111-8111-111111111111';
const tenantB = '22222222-2222-4222-8222-222222222222';
const callers = {
  'authorized-reader': () => jwt({ sub: 'reader-01', oid: 'reader-01', tid: tenantA, scp: 'access_as_user', roles: ['InstalledBase.Read'] }),
  'no-role-seller':    () => jwt({ sub: 'seller-01', oid: 'seller-01', tid: tenantA, scp: 'access_as_user', roles: ['CPQ.User'] }),
  'no-scp':            () => jwt({ sub: 'noscp-01', oid: 'noscp-01', tid: tenantA, roles: ['InstalledBase.Read'] }),
  'bad-tid':           () => jwt({ sub: 'badtid-01', oid: 'badtid-01', tid: 'not-a-uuid', scp: 'access_as_user', roles: ['InstalledBase.Read'] }),
  'second-tenant':     () => jwt({ sub: 'tenant2-01', oid: 'tenant2-01', tid: tenantB, scp: 'access_as_user', roles: ['InstalledBase.Read'] }),
  'anonymous': null,
};

// --- Seed data identifiers (deterministic from randomBytes, generated once) ---
function uuid() {
  return randomBytes(16).toString('hex').replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, '$1-$2-$3-$4-$5');
}

const fixtureIds = {
  accountId: uuid(),
  subUuid: uuid(),
  activeAssetId: uuid(),
  terminatedAssetId: uuid(),
  h1AssetId: uuid(),
  h2OldAssetId: uuid(),
  h2SuccessorAssetId: uuid(),
};

const dates = {
  effectiveStart: '2025-01-01',
  effectiveEnd: '2027-12-31',
  terminatedOn: '2026-06-15',
  asOf: new Date().toISOString().slice(0, 10),
  periodStart: '2025-01-01',
  h1d0: '2025-03-01',
  h1d1: '2025-06-01',
  h1d2: '2025-09-01',
  h2d0: '2025-04-01',
  h2d1: '2025-07-01',
  h2d2: '2025-10-01',
};

// --- Expected status per caller per endpoint ---
const expectedStatus = {
  'authorized-reader': [200, 200, 200, 200, 200, 200, 200],
  'no-role-seller':    [403, 403, 403, 403, 403, 403, 403],
  'no-scp':            [403, 403, 403, 403, 403, 403, 403],
  'bad-tid':           [200, 404, 404, 404, 200, 200, 200],
  'second-tenant':     [200, 404, 404, 404, 200, 200, 200],
  'anonymous':         [401, 401, 401, 401, 401, 401, 401],
};

// Route distinction: for each endpoint, what an authorized reader vs an empty/denied response body looks like
const routeDistinction = {
  E1: { label: 'list', dataShape: 'ApiResponse<List<AssetDto>>', emptyData: '[]', dataClass: 'array', emptyMeaning: 'tenant sees no assets (bad-tid/second-tenant)' },
  E2: { label: 'get', dataShape: 'ApiResponse<AssetDto>', emptyData: null, dataClass: 'object', emptyMeaning: '404 ResourceNotFound (bad-tid/second-tenant/non-existent)' },
  E3: { label: 'history', dataShape: 'ApiResponse<List<AssetHistoryEntryDto>>', emptyData: null, dataClass: 'array', emptyMeaning: '404 ResourceNotFound' },
  E4: { label: 'chain', dataShape: 'ApiResponse<SupersedeChainDto>', emptyData: null, dataClass: 'object', emptyMeaning: '404 ResourceNotFound' },
  E5: { label: 'asOf', dataShape: 'ApiResponse<List<InstalledAssetDto>>', emptyData: '[]', dataClass: 'array', emptyMeaning: 'no assets in installed base at date (bad-tid/second-tenant)' },
  E6: { label: 'renewals', dataShape: 'ApiResponse<UpcomingRenewalsReport>', emptyData: 'assetCount=0,assets=[]', dataClass: 'object', emptyMeaning: 'no renewals in window (bad-tid/second-tenant)' },
  E7: { label: 'churn', dataShape: 'ApiResponse<AssetChurnReport>', emptyData: 'eventCount=0,events=[]', dataClass: 'object', emptyMeaning: 'no churn in period (bad-tid/second-tenant)' },
};

// --- Evidence structure ---
const evidence = {
  runner: 'drg921-ac7-body',
  sourceHead,
  sourceHeadVerified: sourceHead === EXPECTED_HEAD,
  worktreeClean: !gitStatus,
  startedUtc: new Date().toISOString(),
  completedUtc: null,
  provenance: { jarSha256: null, gatewaySha256: null, javaVersion: null, mavenVersion: null, scriptSha256: null },
  sanitizedEnv: null,
  totalCases: 42,
  passed: 0,
  failed: 0,
  blocked: 0,
  entries: [],
  fixtureJwksReads: 0,
  apiBaseUrl: 'http://127.0.0.1:28087',
  routeDistinction,
  hypotheses: { h1: null, h2: null },
  fixture: null,
  teardown: null,
};

// --- Print plan mode ---
if (PRINT_PLAN) {
  console.log('=== DRG-921 Body-Assertion Plan ===\n');
  console.log(`Expected HEAD: ${EXPECTED_HEAD}`);
  console.log(`Compose project: drg921body`);
  console.log(`Ports: 28999 (issuer), 25432 (pg), 26379 (redis), 28087 (CAM), 28080 (gw)`);
  console.log(`Dead sentinels: 19999, 29092 (must remain unbound)\n`);

  console.log('--- 42-Case Status + Body Matrix ---\n');
  const epLabels = ['E1:list', 'E2:get', 'E3:history', 'E4:chain', 'E5:asOf', 'E6:renewals', 'E7:churn'];
  console.log(`${'Caller'.padEnd(20)} ${epLabels.map(e => e.padEnd(14)).join('')}`);
  console.log('-'.repeat(20 + 14 * 7));
  for (const [caller, statuses] of Object.entries(expectedStatus)) {
    const cells = statuses.map((s, i) => {
      const ep = `E${i + 1}`;
      const rd = routeDistinction[ep];
      let body;
      if (s === 401) body = 'err-body';
      else if (s === 403) body = 'err-body';
      else if (s === 404) body = 'err-body';
      else if (s === 200 && (caller === 'bad-tid' || caller === 'second-tenant')) body = 'empty-data';
      else body = 'has-data';
      return `${s}/${body}`.padEnd(14);
    });
    console.log(`${caller.padEnd(20)} ${cells.join('')}`);
  }

  console.log('\n--- H1 Hypothesis (TERMINATED asset) ---');
  console.log('  Seed: CREATED q10 d0=2025-03-01, TERMINATED d1=2025-06-01, AMENDED q4 d2=2025-09-01');
  console.log('  asOf before exit (d0): asset present q10 ACTIVE');
  console.log('  asOf on/after exit (d1): asset absent (fold returns null on TERMINATED)');
  console.log('  history: 3 rows (CREATED, TERMINATED, AMENDED — but AMENDED after TERMINATED is not processed by fold)');
  console.log('  churn: 1 event TERMINATED q10, 0 DOWNSIZED');

  console.log('\n--- H2 Hypothesis (SUPERSEDED chain) ---');
  console.log('  Seed: old CREATED q10 d0=2025-04-01, SUPERSEDED order2 d1=2025-07-01 → successor');
  console.log('        successor CREATED same d1, old AMENDED q4 order3 same d1, old TERMINATED d2=2025-10-01');
  console.log('  asOf before supersede (d0): old present q10, successor absent');
  console.log('  asOf on supersede (d1): old absent (SUPERSEDED → null), successor present q10');
  console.log('  history(old): 4 rows (CREATED, SUPERSEDED, AMENDED, TERMINATED)');
  console.log('  chain(old): successors=[{successor, distance=1}]');
  console.log('  churn(old): 0 events (SUPERSEDED causes early return before TERMINATED)');

  console.log('\n--- Body Assertion Strategy ---');
  console.log('  For 200 responses:');
  console.log('    - Parse JSON, verify ApiResponse wrapper (success=true, data present)');
  console.log('    - Verify data shape matches route distinction (array/object/report)');
  console.log('    - For authorized-reader: verify data is non-empty, contains seeded fixture data');
  console.log('    - For bad-tid/second-tenant: verify data is empty ([] or count=0)');
  console.log('  For 401/403/404 responses:');
  console.log('    - Verify JSON body has success=false');
  console.log('    - Capture error shape for evidence');
  console.log('  SHA-256 of response body recorded for every case');

  console.log('\nTotal: 42 status cases + H1 (6 assertions) + H2 (8 assertions)');
  process.exit(0);
}

// --- Sanitized child env ---
const JAVA_HOME = (() => {
  try {
    return execSync('readlink -f $(which java)', { encoding: 'utf8' }).trim().replace(/\/bin\/java$/, '');
  } catch { return ''; }
})();

function buildChildEnv(extras = {}) {
  const env = { ...process.env };
  for (const key of Object.keys(env)) {
    if (/^AZURE_/i.test(key)
      || /^OPENCRM_SECURITY_CLIENT_FEDERATED/i.test(key)
      || /^OPENCRM_GATEWAY_LOGIN_/i.test(key)
      || /^OPENCRM_ENV$/i.test(key)
      || /^JEV_/i.test(key)
      || /^SPRING_PROFILES_ACTIVE$/i.test(key)
      || /_URI$/i.test(key)
      || /^KAFKA_BOOTSTRAP_SERVERS$/i.test(key)
      || /^DB_/i.test(key)
      || /^REDIS_/i.test(key)
      || /^SPRING_DATA_REDIS_/i.test(key)
      || /^SPRING_DATASOURCE_/i.test(key)) {
      delete env[key];
    }
  }
  if (JAVA_HOME) env.JAVA_HOME = JAVA_HOME;
  env.NX_DAEMON = 'false';
  return { ...env, ...extras };
}

// --- Process management (detached spawn, process group kill) ---
const children = [];

function launchProcess(label, command, args, opts = {}) {
  return new Promise((resolve, reject) => {
    const logLines = [];
    console.log(`Starting ${label}...`);
    const child = spawn(command, args, {
      cwd: opts.cwd || root,
      env: opts.env || buildChildEnv(),
      stdio: ['ignore', 'pipe', 'pipe'],
      detached: true,
    });
    children.push({ label, child, pid: child.pid });
    let resolved = false;
    const readyPattern = opts.readyPattern || /Started .* in/;
    const failPattern = opts.failPattern;
    const onData = (data) => {
      const lines = data.toString().split('\n');
      for (const line of lines) {
        logLines.push(line);
        if (!resolved && readyPattern.test(line)) {
          resolved = true;
          clearTimeout(timer);
          resolve({ child, logLines });
        }
        if (!resolved && failPattern && failPattern.test(line)) {
          resolved = true;
          clearTimeout(timer);
          reject(new Error(`${label} failed: ${line}`));
        }
      }
    };
    child.stdout.on('data', onData);
    child.stderr.on('data', onData);
    child.on('exit', (code) => {
      if (!resolved) {
        resolved = true;
        clearTimeout(timer);
        reject(new Error(`${label} exited with code ${code} before ready`));
      }
    });
    const timer = setTimeout(() => {
      if (!resolved) {
        resolved = true;
        reject(new Error(`${label} did not become ready within 180s`));
      }
    }, 180000);
  });
}

function killAll() {
  for (const { label, child } of [...children].reverse()) {
    try {
      console.log(`Stopping ${label} (pid ${child.pid})...`);
      process.kill(-child.pid, 'SIGTERM');
    } catch {
      try { child.kill('SIGTERM'); } catch {}
    }
  }
  // Wait up to 15s for exits, then SIGKILL survivors
  const deadline = Date.now() + 15000;
  for (const { label, child } of children) {
    while (Date.now() < deadline) {
      try { process.kill(child.pid, 0); } catch { break; }
      execSync('sleep 0.5');
    }
    try {
      process.kill(child.pid, 0);
      console.log(`SIGKILL ${label} (pid ${child.pid}) — did not exit in 15s`);
      try { process.kill(-child.pid, 'SIGKILL'); } catch {}
      try { child.kill('SIGKILL'); } catch {}
    } catch { /* already dead */ }
  }
  // Confirm process groups are gone
  for (const { label, child } of children) {
    try {
      process.kill(-child.pid, 0);
      console.warn(`WARNING: process group ${child.pid} (${label}) still alive after SIGKILL`);
    } catch { /* expected */ }
  }
}

// --- Docker compose for drg921body project ---
async function startInfra() {
  const composeFile = path.join(root, 'docker-compose.drg921body.yml');
  const compose = `
services:
  postgres:
    image: postgres:16-alpine
    container_name: drg921body-postgres
    environment:
      POSTGRES_USER: drg921body
      POSTGRES_PASSWORD: drg921bodylocal
      POSTGRES_DB: opencrm_drg921body
    ports:
      - "127.0.0.1:25432:5432"
    volumes:
      - drg921body_pgdata:/var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U drg921body"]
      interval: 5s
      timeout: 3s
      retries: 10
    networks: [drg921body]

  redis:
    image: redis:8-alpine
    container_name: drg921body-redis
    ports:
      - "127.0.0.1:26379:6379"
    healthcheck:
      test: ["CMD", "redis-cli", "ping"]
      interval: 5s
      timeout: 3s
      retries: 10
    networks: [drg921body]

volumes:
  drg921body_pgdata:

networks:
  drg921body:
    name: drg921body-network
`.trim();
  await writeFile(composeFile, compose + '\n');
  console.log('Starting Postgres and Redis containers (project: drg921body)...');
  execSync('docker compose -f docker-compose.drg921body.yml -p drg921body up -d --wait', { cwd: root, stdio: 'inherit' });
  console.log('Postgres and Redis ready.');
}

// --- Body hashing ---
function bodySha256(buf) {
  return createHash('sha256').update(buf).digest('hex');
}

// --- HTTP fetcher with body capture ---
async function fetchWithBody(url, headers) {
  const res = await fetch(url, { headers, redirect: 'error', signal: AbortSignal.timeout(15000) });
  const buf = Buffer.from(await res.arrayBuffer());
  let json = null;
  try { json = JSON.parse(buf.toString('utf8')); } catch {}
  return { status: res.status, contentType: res.headers.get('content-type') || '', buf, json };
}

// --- Seed data ---
let fixture;

async function seedData() {
  const { accountId, subUuid, activeAssetId, terminatedAssetId, h1AssetId, h2OldAssetId, h2SuccessorAssetId } = fixtureIds;

  const sql = `
SET search_path TO contract;

-- Subscription for tenant A
INSERT INTO subscriptions (uuid, subscription_number, customer_id, quote_id, status, plan_name,
  start_date, end_date, renewal_date, mrr, arr, currency_code, tenant_id, created_at, version)
VALUES ('${subUuid}', 'DRG921B-SUB-001', '${accountId}', 'DRG921B-Q-001', 'ACTIVE', 'DRG-921 Body Test Plan',
  '${dates.effectiveStart}', '${dates.effectiveEnd}', '${dates.effectiveEnd}', 100.00, 1200.00, 'USD',
  '${tenantA}', NOW(), 0);

-- Active asset (ACTIVE status, used by E1 list, E2 get)
INSERT INTO assets (uuid, account_id, contract_line_id, subscription_id, product_ref, quantity,
  status, effective_start, effective_end, created_at, version)
VALUES ('${activeAssetId}', '${accountId}', 'DRG921B-CL-001',
  (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921B-PRODUCT-A', 10, 'ACTIVE', '${dates.effectiveStart}', '${dates.effectiveEnd}', NOW(), 0);

-- Terminated asset (for E3 history, E4 chain)
INSERT INTO assets (uuid, account_id, contract_line_id, subscription_id, product_ref, quantity,
  status, effective_start, effective_end, created_at, version)
VALUES ('${terminatedAssetId}', '${accountId}', 'DRG921B-CL-002',
  (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921B-PRODUCT-B', 5, 'TERMINATED', '${dates.effectiveStart}', '${dates.terminatedOn}', NOW(), 0);

-- H1 asset: CREATED q10 d0, TERMINATED d1, AMENDED q4 d2 (post-exit amend never processed by fold)
INSERT INTO assets (uuid, account_id, contract_line_id, subscription_id, product_ref, quantity,
  status, effective_start, effective_end, created_at, version)
VALUES ('${h1AssetId}', '${accountId}', 'DRG921B-CL-H1',
  (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921B-PRODUCT-H1', 10, 'TERMINATED', '${dates.h1d0}', '${dates.h1d1}', NOW(), 0);

-- H2 old asset: SUPERSEDED
INSERT INTO assets (uuid, account_id, contract_line_id, subscription_id, product_ref, quantity,
  status, effective_start, effective_end, superseded_by, created_at, version)
VALUES ('${h2OldAssetId}', '${accountId}', 'DRG921B-CL-H2OLD',
  (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921B-PRODUCT-H2', 10, 'TERMINATED', '${dates.h2d0}', '${dates.h2d2}', '${h2SuccessorAssetId}', NOW(), 0);

-- H2 successor asset: ACTIVE
INSERT INTO assets (uuid, account_id, contract_line_id, subscription_id, product_ref, quantity,
  status, effective_start, effective_end, supersedes, created_at, version)
VALUES ('${h2SuccessorAssetId}', '${accountId}', 'DRG921B-CL-H2NEW',
  (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921B-PRODUCT-H2', 10, 'ACTIVE', '${dates.h2d1}', '${dates.effectiveEnd}', '${h2OldAssetId}', NOW(), 0);

-- === ASSET HISTORY ROWS ===

-- Active asset: CREATED
INSERT INTO asset_history (event_id, asset_id, account_id, event_type, effective_date, effective_end,
  contract_line_id, subscription_id, product_ref, quantity, applied_order)
VALUES ('${uuid()}', '${activeAssetId}', '${accountId}', 'CREATED', '${dates.effectiveStart}', '${dates.effectiveEnd}',
  'DRG921B-CL-001', (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921B-PRODUCT-A', 10, 1);

-- Terminated asset: CREATED + TERMINATED
INSERT INTO asset_history (event_id, asset_id, account_id, event_type, effective_date, effective_end,
  contract_line_id, subscription_id, product_ref, quantity, applied_order)
VALUES ('${uuid()}', '${terminatedAssetId}', '${accountId}', 'CREATED', '${dates.effectiveStart}', '${dates.effectiveEnd}',
  'DRG921B-CL-002', (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921B-PRODUCT-B', 5, 1);

INSERT INTO asset_history (event_id, asset_id, account_id, event_type, effective_date,
  contract_line_id, subscription_id, product_ref, applied_order)
VALUES ('${uuid()}', '${terminatedAssetId}', '${accountId}', 'TERMINATED', '${dates.terminatedOn}',
  'DRG921B-CL-002', (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921B-PRODUCT-B', 2);

-- H1: CREATED q10 d0, TERMINATED d1, AMENDED q4 d2
INSERT INTO asset_history (event_id, asset_id, account_id, event_type, effective_date, effective_end,
  contract_line_id, subscription_id, product_ref, quantity, applied_order)
VALUES ('${uuid()}', '${h1AssetId}', '${accountId}', 'CREATED', '${dates.h1d0}', '${dates.effectiveEnd}',
  'DRG921B-CL-H1', (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921B-PRODUCT-H1', 10, 1);

INSERT INTO asset_history (event_id, asset_id, account_id, event_type, effective_date,
  contract_line_id, subscription_id, product_ref, applied_order)
VALUES ('${uuid()}', '${h1AssetId}', '${accountId}', 'TERMINATED', '${dates.h1d1}',
  'DRG921B-CL-H1', (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921B-PRODUCT-H1', 2);

INSERT INTO asset_history (event_id, asset_id, account_id, event_type, effective_date, effective_end,
  contract_line_id, subscription_id, product_ref, quantity, applied_order)
VALUES ('${uuid()}', '${h1AssetId}', '${accountId}', 'AMENDED', '${dates.h1d2}', '${dates.effectiveEnd}',
  'DRG921B-CL-H1', (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921B-PRODUCT-H1', 4, 3);

-- H2 old: CREATED q10 d0, SUPERSEDED order2 d1 -> successor, AMENDED q4 order3 d1, TERMINATED d2
INSERT INTO asset_history (event_id, asset_id, account_id, event_type, effective_date, effective_end,
  contract_line_id, subscription_id, product_ref, quantity, applied_order)
VALUES ('${uuid()}', '${h2OldAssetId}', '${accountId}', 'CREATED', '${dates.h2d0}', '${dates.effectiveEnd}',
  'DRG921B-CL-H2OLD', (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921B-PRODUCT-H2', 10, 1);

INSERT INTO asset_history (event_id, asset_id, account_id, event_type, effective_date,
  predecessor_asset_id, successor_asset_id, applied_order)
VALUES ('${uuid()}', '${h2OldAssetId}', '${accountId}', 'SUPERSEDED', '${dates.h2d1}',
  '${h2OldAssetId}', '${h2SuccessorAssetId}', 2);

INSERT INTO asset_history (event_id, asset_id, account_id, event_type, effective_date, effective_end,
  contract_line_id, subscription_id, product_ref, quantity, applied_order)
VALUES ('${uuid()}', '${h2OldAssetId}', '${accountId}', 'AMENDED', '${dates.h2d1}', '${dates.effectiveEnd}',
  'DRG921B-CL-H2OLD', (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921B-PRODUCT-H2', 4, 3);

INSERT INTO asset_history (event_id, asset_id, account_id, event_type, effective_date,
  contract_line_id, subscription_id, product_ref, applied_order)
VALUES ('${uuid()}', '${h2OldAssetId}', '${accountId}', 'TERMINATED', '${dates.h2d2}',
  'DRG921B-CL-H2OLD', (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921B-PRODUCT-H2', 4);

-- H2 successor: CREATED d1
INSERT INTO asset_history (event_id, asset_id, account_id, event_type, effective_date, effective_end,
  contract_line_id, subscription_id, product_ref, quantity, applied_order)
VALUES ('${uuid()}', '${h2SuccessorAssetId}', '${accountId}', 'CREATED', '${dates.h2d1}', '${dates.effectiveEnd}',
  'DRG921B-CL-H2NEW', (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921B-PRODUCT-H2', 10, 1);
`;
  console.log('Seeding fixture data (base + H1 + H2)...');
  const seedFile = path.join(artifacts, 'seed.sql');
  await writeFile(seedFile, sql);
  execSync(`cat "${seedFile}" | docker exec -i drg921body-postgres psql -U drg921body -d opencrm_drg921body`, {
    stdio: 'inherit', shell: true,
  });

  const activeNumericId = execSync(
    `docker exec drg921body-postgres psql -U drg921body -d opencrm_drg921body -t -A -c "SELECT id FROM contract.assets WHERE uuid = '${activeAssetId}'"`,
    { encoding: 'utf8' },
  ).trim();
  assert.ok(/^\d+$/.test(activeNumericId), `Active asset numeric id must be a number, got: ${activeNumericId}`);

  const totalAssets = execSync(
    `docker exec drg921body-postgres psql -U drg921body -d opencrm_drg921body -t -A -c "SELECT count(*) FROM contract.assets WHERE account_id = '${accountId}'"`,
    { encoding: 'utf8' },
  ).trim();
  const totalHistory = execSync(
    `docker exec drg921body-postgres psql -U drg921body -d opencrm_drg921body -t -A -c "SELECT count(*) FROM contract.asset_history WHERE account_id = '${accountId}'"`,
    { encoding: 'utf8' },
  ).trim();
  console.log(`Seeded: ${totalAssets} assets, ${totalHistory} history rows for account ${accountId}`);

  fixture = {
    ...fixtureIds,
    ...dates,
    activeNumericId,
    totalAssets: parseInt(totalAssets),
    totalHistory: parseInt(totalHistory),
  };
  evidence.fixture = fixture;
  await writeFile(path.join(artifacts, 'fixture.json'), JSON.stringify(fixture, null, 2) + '\n');
}

// --- Endpoints (uses fixture) ---
const camBase = 'http://127.0.0.1:28087';

function endpoints() {
  const a = encodeURIComponent(fixture.accountId);
  return [
    { id: 'E1', path: `/api/v1/assets?accountId=${a}`, label: 'list' },
    { id: 'E2', path: `/api/v1/assets/${fixture.activeNumericId}`, label: 'get' },
    { id: 'E3', path: `/api/v1/assets/${fixture.terminatedAssetId}/history`, label: 'history' },
    { id: 'E4', path: `/api/v1/assets/${fixture.terminatedAssetId}/supersede-chain`, label: 'chain' },
    { id: 'E5', path: `/api/v1/assets?accountId=${a}&asOf=${fixture.asOf}`, label: 'asOf' },
    { id: 'E6', path: `/api/v1/assets/reports/upcoming-renewals?accountId=${a}&windowStart=${fixture.asOf}&windowEnd=${fixture.effectiveEnd}`, label: 'renewals' },
    { id: 'E7', path: `/api/v1/assets/reports/churn?accountId=${a}&periodStart=${fixture.periodStart}&periodEnd=${fixture.asOf}`, label: 'churn' },
  ];
}

// --- Body assertion helpers ---
function assertApiWrapper(json, expectSuccess) {
  assert.ok(json !== null && typeof json === 'object', 'Response must be JSON object');
  assert.equal(typeof json.success, 'boolean', 'ApiResponse.success must be boolean');
  if (expectSuccess) {
    assert.equal(json.success, true, 'ApiResponse.success must be true for 200');
    assert.ok('data' in json, 'ApiResponse.data must be present for 200');
  } else {
    assert.equal(json.success, false, 'ApiResponse.success must be false for error responses');
  }
}

function classifyData(epId, callerName, json, status, epPath) {
  if (status !== 200) return { dataClass: 'error', isEmpty: true, assertionsPassed: [] };
  const rd = routeDistinction[epId];
  const data = json.data;
  const assertions = [];

  if (rd.dataClass === 'array') {
    assert.ok(Array.isArray(data), `${epId} data must be array`);
    assertions.push('data-is-array');
  } else if (rd.dataClass === 'object') {
    assert.ok(typeof data === 'object' && data !== null && !Array.isArray(data), `${epId} data must be object`);
    assertions.push('data-is-object');
  }

  if (callerName === 'authorized-reader') {
    if (epId === 'E1') {
      assert.equal(data.length, 5, 'E1 authorized-reader: expected 5 assets');
      const uuids = new Set(data.map(a => a.uuid));
      for (const fid of [fixtureIds.activeAssetId, fixtureIds.terminatedAssetId, fixtureIds.h1AssetId, fixtureIds.h2OldAssetId, fixtureIds.h2SuccessorAssetId]) {
        assert.ok(uuids.has(fid), `E1: missing fixture asset ${fid.slice(0,8)}`);
      }
      assertions.push('exact-5-assets', 'all-fixture-uuids-present');
    } else if (epId === 'E2') {
      assert.ok(data.uuid === fixtureIds.activeAssetId || String(data.id) === fixture.activeNumericId, 'E2: asset identity mismatch');
      assert.equal(data.productRef, 'DRG921B-PRODUCT-A', 'E2 productRef');
      assert.equal(Number(data.quantity), 10, 'E2 quantity=10');
      assert.equal(data.status, 'ACTIVE', 'E2 status=ACTIVE');
      assertions.push('exact-asset-identity', 'product-ref', 'quantity-10', 'status-ACTIVE');
    } else if (epId === 'E3') {
      assert.equal(data.length, 2, 'E3: terminated asset has 2 history rows');
      const types = data.map(r => r.eventType).sort();
      assert.deepEqual(types, ['CREATED', 'TERMINATED'], 'E3 event types');
      assertions.push('exact-2-history-rows', 'event-types-CREATED-TERMINATED');
    } else if (epId === 'E4') {
      assert.ok(data.assetId === fixtureIds.terminatedAssetId, 'E4: chain assetId');
      assert.deepEqual(data.predecessors, [], 'E4: no predecessors');
      assert.deepEqual(data.successors, [], 'E4: no successors');
      assertions.push('chain-identity', 'no-predecessors', 'no-successors');
    } else if (epId === 'E5') {
      assert.equal(data.length, 2, 'E5: asOf today should show 2 assets (active + h2Successor)');
      const uuids = new Set(data.map(a => a.assetId));
      assert.ok(uuids.has(fixtureIds.activeAssetId), 'E5: active asset present');
      assert.ok(uuids.has(fixtureIds.h2SuccessorAssetId), 'E5: h2Successor present');
      assertions.push('exact-2-installed', 'active-present', 'h2successor-present');
    } else if (epId === 'E6') {
      assert.equal(Number(data.assetCount), 2, 'E6: 2 assets in renewal window (active + h2Successor)');
      assert.ok(Array.isArray(data.assets), 'E6: assets is array');
      assert.equal(data.assets.length, 2, 'E6: assets array length=2');
      const rUuids = new Set(data.assets.map(a => a.assetId));
      assert.ok(rUuids.has(fixtureIds.activeAssetId), 'E6: active asset in renewals');
      assert.ok(rUuids.has(fixtureIds.h2SuccessorAssetId), 'E6: h2Successor in renewals');
      assertions.push('renewals-assetCount-2', 'renewals-exact-uuids');
    } else if (epId === 'E7') {
      assert.ok(Array.isArray(data.events), 'E7: events is array');
      assert.equal(Number(data.eventCount), 2, 'E7: 2 churn events (terminated + h1)');
      assert.equal(Number(data.assetCount), 2, 'E7: assetCount=2');
      assert.equal(Number(data.quantityChurned), 15, 'E7: quantityChurned=15 (5 + 10)');
      const terminated = data.events.filter(e => e.churnKind === 'TERMINATED');
      const downsized = data.events.filter(e => e.churnKind === 'DOWNSIZED');
      assert.equal(terminated.length, 2, 'E7: 2 TERMINATED events');
      assert.equal(downsized.length, 0, 'E7: 0 DOWNSIZED events');
      assertions.push('churn-eventCount-2', 'churn-assetCount-2', 'churn-quantityChurned-15', 'churn-0-DOWNSIZED');
    }
  } else if (callerName === 'bad-tid' || callerName === 'second-tenant') {
    if (epId === 'E1' || epId === 'E5') {
      assert.equal(data.length, 0, `${epId} ${callerName}: must see empty array`);
      assertions.push('data-empty-array');
    } else if (epId === 'E6') {
      assert.equal(Number(data.assetCount), 0, `${epId} ${callerName}: assetCount=0`);
      assert.ok(Array.isArray(data.assets), `${epId} ${callerName}: assets array`);
      assert.equal(data.assets.length, 0, `${epId} ${callerName}: assets empty`);
      assertions.push('renewals-empty');
    } else if (epId === 'E7') {
      assert.equal(Number(data.eventCount), 0, `${epId} ${callerName}: eventCount=0`);
      assert.ok(Array.isArray(data.events), `${epId} ${callerName}: events array`);
      assert.equal(data.events.length, 0, `${epId} ${callerName}: events empty`);
      assertions.push('churn-empty');
    }
  }

  const isEmpty = Array.isArray(data) ? data.length === 0
    : (typeof data === 'object' && data !== null && 'assetCount' in data) ? Number(data.assetCount) === 0
    : false;
  return { dataClass: rd.dataClass, isEmpty, assertionsPassed: assertions };
}

function checkNoFixtureLeak(bodyStr, callerName, epPath) {
  if (!bodyStr) return [];
  const leaks = [];
  const canaries = [
    fixtureIds.activeAssetId, fixtureIds.terminatedAssetId, fixtureIds.h1AssetId,
    fixtureIds.h2OldAssetId, fixtureIds.h2SuccessorAssetId, fixtureIds.subUuid,
  ];
  for (const c of canaries) {
    if (epPath.includes(c)) continue;
    if (bodyStr.includes(c)) leaks.push(c);
  }
  for (const prefix of ['DRG921B-PRODUCT-', 'DRG921B-CL-', 'DRG921B-SUB-']) {
    if (bodyStr.includes(prefix)) leaks.push(prefix);
  }
  return leaks;
}

// --- Run single case ---
async function runCase(ep, callerName, expStatus) {
  const entryId = `${ep.id}.${callerName}`;
  const entry = {
    id: entryId, endpoint: `GET ${ep.path}`, caller: callerName,
    expected: expStatus, actual: null, status: 'PENDING', statusResult: null, bodyResult: null, detail: '',
    body: { contentType: null, byteLength: 0, sha256: null, dataClass: null, assertions: [] },
  };
  try {
    const headers = { Accept: 'application/json' };
    if (callerName !== 'anonymous') {
      headers.Authorization = `Bearer ${callers[callerName]()}`;
    }
    const { status, contentType, buf, json } = await fetchWithBody(camBase + ep.path, headers);
    entry.actual = status;
    entry.body.contentType = contentType;
    entry.body.byteLength = buf.length;
    entry.body.sha256 = bodySha256(buf);
    entry.statusResult = (status === expStatus) ? 'PASS' : 'FAIL';

    if (entry.statusResult === 'PASS') {
      try {
        if (status === 200) {
          assertApiWrapper(json, true);
          entry.body.assertions.push('api-wrapper-success');
          const cls = classifyData(ep.id, callerName, json, status, ep.path);
          entry.body.dataClass = cls.dataClass;
          entry.body.assertions.push(...cls.assertionsPassed);
        } else if (status === 401 || status === 403 || status === 404) {
          if (json) {
            assertApiWrapper(json, false);
            entry.body.assertions.push('api-wrapper-error');
          } else {
            entry.body.assertions.push('non-json-error-body');
          }
          entry.body.dataClass = 'error';
        }
        if (callerName !== 'authorized-reader') {
          const bodyStr = buf.toString('utf8');
          const leaks = checkNoFixtureLeak(bodyStr, callerName, ep.path);
          if (leaks.length > 0) {
            throw new Error(`LEAK: ${callerName} response contains fixture data: ${leaks.join(', ')}`);
          }
          entry.body.assertions.push('no-fixture-leak');
        }
        entry.bodyResult = 'PASS';
      } catch (bodyErr) {
        entry.bodyResult = 'FAIL';
        entry.body.assertions.push(`body-fail: ${bodyErr.message}`);
      }
      entry.status = (entry.statusResult === 'PASS' && entry.bodyResult === 'PASS') ? 'PASS' : 'FAIL';
      if (entry.status === 'PASS') evidence.passed++; else evidence.failed++;
      entry.detail = `HTTP ${status} as expected${entry.bodyResult === 'FAIL' ? ', body assertion failed' : ''}, body verified (${entry.body.assertions.join(', ')})`;
    } else {
      entry.status = 'FAIL';
      entry.detail = `Expected ${expStatus}, got ${status}`;
      entry.bodyResult = 'SKIPPED';
      evidence.failed++;
    }
  } catch (err) {
    entry.status = 'BLOCKED';
    entry.detail = err.message;
    evidence.blocked++;
  }
  evidence.entries.push(entry);
  const icon = entry.status === 'PASS' ? 'ok' : entry.status === 'FAIL' ? 'FAIL' : 'BLOCKED';
  console.log(`  [${icon}] ${entryId}: ${entry.detail}`);
}

// --- H1 hypothesis: TERMINATED asset behavior ---
async function runH1() {
  console.log('\n--- H1: TERMINATED asset (DRG-656 local read check) ---\n');
  const h1 = { assertions: [], passed: 0, failed: 0, details: {} };
  const headers = { Accept: 'application/json', Authorization: `Bearer ${callers['authorized-reader']()}` };
  const a = encodeURIComponent(fixture.accountId);

  // asOf before exit (d0): asset present q10 ACTIVE
  const beforeExit = await fetchWithBody(`${camBase}/api/v1/assets?accountId=${a}&asOf=${dates.h1d0}`, headers);
  assert.equal(beforeExit.status, 200);
  const beforeData = beforeExit.json.data;
  const h1Before = beforeData.find(d => d.assetId === fixtureIds.h1AssetId);
  try {
    assert.ok(h1Before, 'H1 asset must be present before exit date');
    assert.equal(Number(h1Before.quantity), 10, 'H1 quantity must be 10 before exit');
    assert.equal(h1Before.status, 'ACTIVE', 'H1 status must be ACTIVE before exit');
    h1.assertions.push('before-exit-present-q10-ACTIVE');
    h1.passed++;
    console.log('  [ok] H1.1: before exit (d0) — asset present q10 ACTIVE');
  } catch (err) {
    h1.assertions.push(`FAIL:before-exit: ${err.message}`);
    h1.failed++;
    console.log(`  [FAIL] H1.1: before exit — ${err.message}`);
  }
  h1.details.beforeExit = { asOf: dates.h1d0, found: !!h1Before, quantity: h1Before?.quantity, status: h1Before?.status, totalInBase: beforeData.length };

  // asOf on/after exit (d1): asset absent
  const afterExit = await fetchWithBody(`${camBase}/api/v1/assets?accountId=${a}&asOf=${dates.h1d1}`, headers);
  assert.equal(afterExit.status, 200);
  const h1After = afterExit.json.data.find(d => d.assetId === fixtureIds.h1AssetId);
  try {
    assert.equal(h1After, undefined, 'H1 asset must be absent on/after TERMINATED date (fold returns null)');
    h1.assertions.push('after-exit-absent');
    h1.passed++;
    console.log('  [ok] H1.2: on/after exit (d1) — asset absent from installed base');
  } catch (err) {
    h1.assertions.push(`FAIL:after-exit: ${err.message}`);
    h1.failed++;
    console.log(`  [FAIL] H1.2: on/after exit — ${err.message}`);
  }
  h1.details.afterExit = { asOf: dates.h1d1, found: !!h1After, totalInBase: afterExit.json.data.length };

  // asOf after post-exit amend (d2): asset still absent (AMENDED doesn't resurrect TERMINATED)
  const afterAmend = await fetchWithBody(`${camBase}/api/v1/assets?accountId=${a}&asOf=${dates.h1d2}`, headers);
  try {
    assert.equal(afterAmend.status, 200);
    const h1PostAmend = afterAmend.json.data.find(d => d.assetId === fixtureIds.h1AssetId);
    assert.equal(h1PostAmend, undefined, 'H1 asset must remain absent after post-exit AMENDED (d2) — AMENDED does not resurrect TERMINATED');
    h1.assertions.push('post-exit-amend-still-absent');
    h1.passed++;
    console.log('  [ok] H1.2b: after post-exit AMENDED (d2) — asset still absent (no resurrection)');
  } catch (err) {
    h1.assertions.push(`FAIL:post-exit-amend: ${err.message}`);
    h1.failed++;
    console.log(`  [FAIL] H1.2b: post-exit amend — ${err.message}`);
  }
  h1.details.afterAmend = { asOf: dates.h1d2, found: !!(afterAmend.json.data.find(d => d.assetId === fixtureIds.h1AssetId)) };

  // history: 3 rows
  const histRes = await fetchWithBody(`${camBase}/api/v1/assets/${fixtureIds.h1AssetId}/history`, headers);
  assert.equal(histRes.status, 200);
  const histData = histRes.json.data;
  try {
    assert.equal(histData.length, 3, 'H1 history must have 3 rows (CREATED, TERMINATED, AMENDED)');
    const types = histData.map(r => r.eventType).sort();
    assert.deepEqual(types, ['AMENDED', 'CREATED', 'TERMINATED'], 'H1 history event types');
    h1.assertions.push('history-3-rows');
    h1.passed++;
    console.log('  [ok] H1.3: history — 3 rows (CREATED, TERMINATED, AMENDED)');
  } catch (err) {
    h1.assertions.push(`FAIL:history: ${err.message}`);
    h1.failed++;
    console.log(`  [FAIL] H1.3: history — ${err.message}`);
  }
  h1.details.history = { rowCount: histData.length, eventTypes: histData.map(r => r.eventType) };

  // churn: 1 TERMINATED event q10, 0 DOWNSIZED
  const churnRes = await fetchWithBody(`${camBase}/api/v1/assets/reports/churn?accountId=${a}&periodStart=${dates.h1d0}&periodEnd=${dates.h1d2}`, headers);
  assert.equal(churnRes.status, 200);
  const churnData = churnRes.json.data;
  const h1Churn = churnData.events.filter(e => e.assetId === fixtureIds.h1AssetId);
  try {
    const terminated = h1Churn.filter(e => e.churnKind === 'TERMINATED');
    const downsized = h1Churn.filter(e => e.churnKind === 'DOWNSIZED');
    assert.equal(terminated.length, 1, 'H1 churn: exactly 1 TERMINATED event');
    assert.equal(Number(terminated[0].quantityChurned), 10, 'H1 TERMINATED quantityChurned=10');
    assert.equal(downsized.length, 0, 'H1 churn: 0 DOWNSIZED events');
    h1.assertions.push('churn-1-TERMINATED-q10-0-DOWNSIZED');
    h1.passed++;
    console.log('  [ok] H1.4: churn — 1 TERMINATED q10, 0 DOWNSIZED');
  } catch (err) {
    h1.assertions.push(`FAIL:churn: ${err.message}`);
    h1.failed++;
    console.log(`  [FAIL] H1.4: churn — ${err.message}`);
  }
  h1.details.churn = { h1Events: h1Churn, totalEvents: churnData.events.length };

  evidence.hypotheses.h1 = h1;
  return h1;
}

// --- H2 hypothesis: SUPERSEDED chain behavior ---
async function runH2() {
  console.log('\n--- H2: SUPERSEDED chain (DRG-656 local read check) ---\n');
  const h2 = { assertions: [], passed: 0, failed: 0, details: {} };
  const headers = { Accept: 'application/json', Authorization: `Bearer ${callers['authorized-reader']()}` };
  const a = encodeURIComponent(fixture.accountId);

  // asOf before supersede (d0): old present q10, successor absent
  const beforeSup = await fetchWithBody(`${camBase}/api/v1/assets?accountId=${a}&asOf=${dates.h2d0}`, headers);
  assert.equal(beforeSup.status, 200);
  const beforeData = beforeSup.json.data;
  const oldBefore = beforeData.find(d => d.assetId === fixtureIds.h2OldAssetId);
  const sucBefore = beforeData.find(d => d.assetId === fixtureIds.h2SuccessorAssetId);
  try {
    assert.ok(oldBefore, 'H2 old asset must be present before supersede');
    assert.equal(Number(oldBefore.quantity), 10, 'H2 old quantity=10 before supersede');
    assert.equal(sucBefore, undefined, 'H2 successor must be absent before supersede');
    h2.assertions.push('before-supersede-old-present-q10-successor-absent');
    h2.passed++;
    console.log('  [ok] H2.1: before supersede (d0) — old present q10, successor absent');
  } catch (err) {
    h2.assertions.push(`FAIL:before-supersede: ${err.message}`);
    h2.failed++;
    console.log(`  [FAIL] H2.1: before supersede — ${err.message}`);
  }
  h2.details.beforeSupersede = { asOf: dates.h2d0, oldFound: !!oldBefore, sucFound: !!sucBefore, oldQty: oldBefore?.quantity };

  // asOf on supersede (d1): old absent, successor present q10
  const onSup = await fetchWithBody(`${camBase}/api/v1/assets?accountId=${a}&asOf=${dates.h2d1}`, headers);
  assert.equal(onSup.status, 200);
  const onData = onSup.json.data;
  const oldOn = onData.find(d => d.assetId === fixtureIds.h2OldAssetId);
  const sucOn = onData.find(d => d.assetId === fixtureIds.h2SuccessorAssetId);
  try {
    assert.equal(oldOn, undefined, 'H2 old asset must be absent on supersede date (SUPERSEDED → null)');
    assert.ok(sucOn, 'H2 successor must be present on supersede date');
    assert.equal(Number(sucOn.quantity), 10, 'H2 successor quantity=10');
    h2.assertions.push('on-supersede-old-absent-successor-present-q10');
    h2.passed++;
    console.log('  [ok] H2.2: on supersede (d1) — old absent, successor present q10');
  } catch (err) {
    h2.assertions.push(`FAIL:on-supersede: ${err.message}`);
    h2.failed++;
    console.log(`  [FAIL] H2.2: on supersede — ${err.message}`);
  }
  h2.details.onSupersede = { asOf: dates.h2d1, oldFound: !!oldOn, sucFound: !!sucOn, sucQty: sucOn?.quantity };

  // history(old): 4 rows
  const histRes = await fetchWithBody(`${camBase}/api/v1/assets/${fixtureIds.h2OldAssetId}/history`, headers);
  assert.equal(histRes.status, 200);
  const histData = histRes.json.data;
  try {
    assert.equal(histData.length, 4, 'H2 old history must have 4 rows');
    const types = histData.map(r => r.eventType).sort();
    assert.deepEqual(types, ['AMENDED', 'CREATED', 'SUPERSEDED', 'TERMINATED'], 'H2 old history event types');
    h2.assertions.push('history-4-rows');
    h2.passed++;
    console.log('  [ok] H2.3: history(old) — 4 rows (CREATED, SUPERSEDED, AMENDED, TERMINATED)');
  } catch (err) {
    h2.assertions.push(`FAIL:history: ${err.message}`);
    h2.failed++;
    console.log(`  [FAIL] H2.3: history(old) — ${err.message}`);
  }
  h2.details.history = { rowCount: histData.length, eventTypes: histData.map(r => r.eventType) };

  // chain(old): successors has successor at distance 1
  const chainRes = await fetchWithBody(`${camBase}/api/v1/assets/${fixtureIds.h2OldAssetId}/supersede-chain`, headers);
  assert.equal(chainRes.status, 200);
  const chainData = chainRes.json.data;
  try {
    assert.ok(chainData.successors.length >= 1, 'H2 old chain must have at least 1 successor');
    const hop = chainData.successors.find(s => s.assetId === fixtureIds.h2SuccessorAssetId);
    assert.ok(hop, 'H2 old chain must include the successor asset');
    assert.equal(hop.distance, 1, 'H2 successor must be at distance 1');
    h2.assertions.push('chain-successor-distance-1');
    h2.passed++;
    console.log('  [ok] H2.4: chain(old) — successor at distance 1');
  } catch (err) {
    h2.assertions.push(`FAIL:chain: ${err.message}`);
    h2.failed++;
    console.log(`  [FAIL] H2.4: chain(old) — ${err.message}`);
  }
  h2.details.chain = { successors: chainData.successors, predecessors: chainData.predecessors };

  // churn(old): 0 events (SUPERSEDED causes early return in churnForAsset before TERMINATED)
  const churnRes = await fetchWithBody(`${camBase}/api/v1/assets/reports/churn?accountId=${a}&periodStart=${dates.h2d0}&periodEnd=${dates.h2d2}`, headers);
  assert.equal(churnRes.status, 200);
  const churnData = churnRes.json.data;
  const h2OldChurn = churnData.events.filter(e => e.assetId === fixtureIds.h2OldAssetId);
  try {
    assert.equal(h2OldChurn.length, 0, 'H2 old churn: 0 events (SUPERSEDED early return)');
    h2.assertions.push('old-churn-0-events');
    h2.passed++;
    console.log('  [ok] H2.5: churn(old) — 0 events (SUPERSEDED → early return before TERMINATED)');
  } catch (err) {
    h2.assertions.push(`FAIL:churn: ${err.message}`);
    h2.failed++;
    console.log(`  [FAIL] H2.5: churn(old) — ${err.message}`);
  }
  h2.details.churn = { h2OldEvents: h2OldChurn, totalEvents: churnData.events.length };

  // Tenant isolation: bad-tid and second-tenant
  for (const caller of ['bad-tid', 'second-tenant']) {
    const hdr = { Accept: 'application/json', Authorization: `Bearer ${callers[caller]()}` };

    // asOf checks (various dates should all be empty)
    for (const [label, dt] of [['h2d1', dates.h2d1], ['h1d0', dates.h1d0], ['h2d0', dates.h2d0]]) {
      const res = await fetchWithBody(`${camBase}/api/v1/assets?accountId=${a}&asOf=${dt}`, hdr);
      try {
        assert.equal(res.status, 200);
        assert.equal(res.json.data.length, 0, `${caller} asOf=${label}: empty`);
        h2.assertions.push(`${caller}-empty-asOf-${label}`);
        h2.passed++;
      } catch (err) {
        h2.assertions.push(`FAIL:${caller}-asOf-${label}: ${err.message}`);
        h2.failed++;
        console.log(`  [FAIL] H2.iso ${caller} asOf ${label}: ${err.message}`);
      }
    }

    // history/chain 404s
    for (const [label, assetId] of [['h1', fixtureIds.h1AssetId], ['h2Old', fixtureIds.h2OldAssetId], ['h2Suc', fixtureIds.h2SuccessorAssetId]]) {
      const histRes = await fetchWithBody(`${camBase}/api/v1/assets/${assetId}/history`, hdr);
      try {
        assert.equal(histRes.status, 404, `${caller} history(${label}) must be 404`);
        h2.assertions.push(`${caller}-history-${label}-404`);
        h2.passed++;
      } catch (err) {
        h2.assertions.push(`FAIL:${caller}-history-${label}: ${err.message}`);
        h2.failed++;
        console.log(`  [FAIL] H2.iso ${caller} history(${label}): ${err.message}`);
      }
    }
    const chainRes = await fetchWithBody(`${camBase}/api/v1/assets/${fixtureIds.h2OldAssetId}/supersede-chain`, hdr);
    try {
      assert.equal(chainRes.status, 404, `${caller} chain(h2Old) must be 404`);
      h2.assertions.push(`${caller}-chain-h2Old-404`);
      h2.passed++;
    } catch (err) {
      h2.assertions.push(`FAIL:${caller}-chain-h2Old: ${err.message}`);
      h2.failed++;
      console.log(`  [FAIL] H2.iso ${caller} chain(h2Old): ${err.message}`);
    }

    // empty churn over H1 and H2 windows
    for (const [label, start, end] of [['h1', dates.h1d0, dates.h1d2], ['h2', dates.h2d0, dates.h2d2]]) {
      const cr = await fetchWithBody(`${camBase}/api/v1/assets/reports/churn?accountId=${a}&periodStart=${start}&periodEnd=${end}`, hdr);
      try {
        assert.equal(cr.status, 200);
        assert.equal(Number(cr.json.data.eventCount), 0, `${caller} churn(${label}) eventCount=0`);
        h2.assertions.push(`${caller}-churn-${label}-empty`);
        h2.passed++;
      } catch (err) {
        h2.assertions.push(`FAIL:${caller}-churn-${label}: ${err.message}`);
        h2.failed++;
        console.log(`  [FAIL] H2.iso ${caller} churn(${label}): ${err.message}`);
      }
    }

    console.log(`  [ok] H2.iso: ${caller} tenant isolation checks complete (${h2.assertions.filter(x => x.startsWith(caller)).length} checks)`);
  }

  evidence.hypotheses.h2 = h2;
  return h2;
}

// --- Main ---
async function main() {
  console.log(`\n=== DRG-921 AC-7 Body-Assertion Acceptance ===`);
  console.log(`Source HEAD: ${sourceHead} (verified = ${EXPECTED_HEAD})`);
  console.log(`Timestamp: ${evidence.startedUtc}\n`);

  // Preflight port check including dead sentinels
  const portCheck = execSync("ss -tlnp | grep -E '19999|29092|28999|25432|26379|28080|28087' || true", { encoding: 'utf8' }).trim();
  if (portCheck) {
    throw new Error(`ABORT: ports already bound:\n${portCheck}`);
  }
  console.log('Preflight: all 7 ports clear (5 live + 2 dead sentinels).');

  // Record bindings and git status at start
  evidence.ssBindings = execSync("ss -tlnp | grep -E '127\\.0\\.0\\.1' | head -20 || true", { encoding: 'utf8' }).trim();
  evidence.gitStatusStart = execSync('git status --porcelain', { cwd: root, encoding: 'utf8' }).trim();

  // RAM check
  const memInfo = execSync("free -g | grep Mem | awk '{print $7}'", { encoding: 'utf8' }).trim();
  console.log(`Free RAM: ${memInfo} GB`);
  if (parseInt(memInfo) < 4) {
    throw new Error(`ABORT: less than 4 GB free RAM (${memInfo} GB)`);
  }

  await mkdir(artifacts, { recursive: true });

  // Capture provenance
  const javaVer = execSync('java -version 2>&1 | head -1', { env: buildChildEnv(), encoding: 'utf8' }).trim();
  evidence.provenance.javaVersion = javaVer;
  try {
    evidence.provenance.mavenVersion = execSync('./mvnw --version 2>&1 | head -1', {
      cwd: path.join(root, 'backend'), env: buildChildEnv(), encoding: 'utf8',
    }).trim();
  } catch {}
  const scriptContent = await readFile(fileURLToPath(import.meta.url));
  evidence.provenance.scriptSha256 = bodySha256(scriptContent);

  // Capture sanitized env summary
  const childEnv = buildChildEnv();
  const dangerousKeys = Object.keys(childEnv).filter(k =>
    /AZURE|OPENCRM_SECURITY|SPRING_PROFILES|KAFKA|SPRING_DATASOURCE|SPRING_DATA_REDIS|DB_|REDIS_|JEV_|_URI$/i.test(k));
  evidence.sanitizedEnv = {
    strippedCount: Object.keys(process.env).length - Object.keys(childEnv).length,
    dangerousKeysLeaked: dangerousKeys,
    NX_DAEMON: childEnv.NX_DAEMON,
    JAVA_HOME: childEnv.JAVA_HOME || 'not set',
  };
  assert.equal(dangerousKeys.length, 0, `Dangerous env keys leaked: ${dangerousKeys.join(', ')}`);

  // Start synthetic JWT issuer
  await new Promise((resolve) => issuerServer.listen(28999, '127.0.0.1', resolve));
  console.log('Synthetic JWT issuer listening on 127.0.0.1:28999');

  // Start infra
  await startInfra();

  // Build jars
  console.log('\nBuilding CAM jar...');
  execSync('./mvnw -pl services/contract-asset-management -am -DskipTests package -q', {
    cwd: path.join(root, 'backend'), env: buildChildEnv(), stdio: 'inherit', timeout: 300000,
  });
  const camJarPath = execSync('ls services/contract-asset-management/target/*.jar', {
    cwd: path.join(root, 'backend'), encoding: 'utf8',
  }).trim();
  evidence.provenance.jarSha256 = execSync(`sha256sum ${camJarPath}`, {
    cwd: path.join(root, 'backend'), encoding: 'utf8',
  }).trim().split(/\s+/)[0];
  console.log(`CAM jar SHA: ${evidence.provenance.jarSha256}`);

  console.log('\nBuilding gateway jar...');
  execSync('./mvnw -pl services/gateway-service -am -DskipTests package -q', {
    cwd: path.join(root, 'backend'), env: buildChildEnv(), stdio: 'inherit', timeout: 300000,
  });
  const gwJarPath = execSync('ls services/gateway-service/target/*.jar', {
    cwd: path.join(root, 'backend'), encoding: 'utf8',
  }).trim();
  evidence.provenance.gatewaySha256 = execSync(`sha256sum ${gwJarPath}`, {
    cwd: path.join(root, 'backend'), encoding: 'utf8',
  }).trim().split(/\s+/)[0];
  console.log(`Gateway jar SHA: ${evidence.provenance.gatewaySha256}`);

  // Launch CAM
  const { logLines: camLog } = await launchProcess('CAM', 'java', [
    '-jar', camJarPath,
    '--server.port=28087',
    '--server.address=127.0.0.1',
    '--spring.profiles.active=test',
    '--spring.datasource.url=jdbc:postgresql://127.0.0.1:25432/opencrm_drg921body?currentSchema=contract',
    '--spring.datasource.username=drg921body',
    '--spring.datasource.password=drg921bodylocal',
    '--spring.jpa.hibernate.ddl-auto=validate',
    '--spring.flyway.enabled=true',
    '--spring.flyway.default-schema=contract',
    '--spring.flyway.schemas=contract',
    '--spring.kafka.bootstrap-servers=127.0.0.1:29092',
    '--spring.kafka.listener.auto-startup=false',
    '--opencrm.security.mode=jwt',
    `--opencrm.security.jwt.issuer-uri=${issuerUrl}`,
    '--opencrm.security.jwt.jwk-set-uri=http://127.0.0.1:28999/jwks',
    `--opencrm.security.jwt.audiences=${audience}`,
    '--opencrm.erp-sync.enabled=false',
  ], { cwd: path.join(root, 'backend') });

  // Kafka guard
  const kafkaJoin = camLog.some(l => /group.?join|consumer.*contract-asset-management/i.test(l));
  if (kafkaJoin) throw new Error('ABORT: CAM log shows Kafka group join');
  evidence.camKafkaGuard = 'PASS';

  const camProfile = camLog.find(l => /active profile|profile is active|No active profile set|falling back.*default|profiles.*active/i.test(l)) || 'not captured';
  evidence.camActiveProfile = camProfile;
  console.log(`CAM started. Profile: ${camProfile}.`);

  // Seed data
  await seedData();

  // Launch Gateway
  const { logLines: gwLog } = await launchProcess('Gateway', 'java', [
    '-jar', gwJarPath,
    '--server.port=28080',
    '--server.address=127.0.0.1',
    '--spring.data.redis.host=127.0.0.1',
    '--spring.data.redis.port=26379',
    '--opencrm.security.mode=jwt',
    `--opencrm.security.jwt.issuer-uri=${issuerUrl}`,
    '--opencrm.security.jwt.jwk-set-uri=http://127.0.0.1:28999/jwks',
    `--opencrm.security.jwt.audiences=${audience}`,
    '--CONTRACT_ASSET_MANAGEMENT_URI=http://127.0.0.1:28087',
    '--CRM_SERVICE_URI=http://127.0.0.1:19999',
    '--PRICING_SERVICE_URI=http://127.0.0.1:19999',
    '--PRICEBOOK_SERVICE_URI=http://127.0.0.1:19999',
    '--PRODUCT_SERVICE_URI=http://127.0.0.1:19999',
    '--QUOTE_SERVICE_URI=http://127.0.0.1:19999',
    '--CONFIGURATION_ENGINE_URI=http://127.0.0.1:19999',
    '--APPROVAL_ROUTING_URI=http://127.0.0.1:19999',
    '--DOCUMENT_GENERATION_URI=http://127.0.0.1:19999',
    '--AI_SERVICE_URI=http://127.0.0.1:19999',
    '--COMMUNICATION_SERVICE_URI=http://127.0.0.1:19999',
    '--FRONTEND_URL=http://127.0.0.1:24200',
    '--CORS_ALLOWED_ORIGINS=http://127.0.0.1:24200,http://localhost:24200',
  ], { cwd: path.join(root, 'backend') });

  // Dev mode guard
  const devProfile = gwLog.some(l =>
    /opencrm\.security\.mode=dev/i.test(l) || /permits every request without authentication/i.test(l));
  if (devProfile) throw new Error('ABORT: Gateway running in dev mode');
  evidence.gatewayDevGuard = 'PASS';
  evidence.gatewayActiveProfile = gwLog.find(l => /active profile|profile is active|No active profile set|falling back.*default|profiles.*active/i.test(l)) || 'not captured';

  // Sentinel ports
  const sentinelCheck = execSync("ss -tlnp | grep -E '19999|29092' || true", { encoding: 'utf8' }).trim();
  if (sentinelCheck) throw new Error(`ABORT: sentinel ports bound:\n${sentinelCheck}`);
  evidence.sentinelPortCheck = 'PASS';
  console.log('Gateway started. Sentinels clear.\n');

  // --- Run 42-case API matrix with body assertions ---
  if (!HYPOTHESES_ONLY) {
    console.log('--- API Matrix (42 cases with body assertions) ---\n');
    const eps = endpoints();
    for (const callerName of Object.keys(callers)) {
      console.log(`\nCaller: ${callerName}`);
      const exp = expectedStatus[callerName];
      for (let i = 0; i < eps.length; i++) {
        await runCase(eps[i], callerName, exp[i]);
      }
    }
  }

  // --- H1/H2 hypotheses ---
  const h1 = await runH1();
  const h2 = await runH2();

  // --- Summary ---
  evidence.fixtureJwksReads = fixtureJwksReads;
  evidence.completedUtc = new Date().toISOString();

  if (!HYPOTHESES_ONLY) {
    console.log(`\n--- Results ---`);
    console.log(`42-case matrix: ${evidence.passed} passed, ${evidence.failed} failed, ${evidence.blocked} blocked`);

    const counts = { 200: 0, 401: 0, 403: 0, 404: 0 };
    for (const e of evidence.entries) {
      if (e.status === 'PASS' && e.expected in counts) counts[e.expected]++;
    }
    console.log(`Status totals: 200=${counts[200]}/15, 403=${counts[403]}/14, 401=${counts[401]}/7, 404=${counts[404]}/6`);
  }

  console.log(`\nH1: ${h1.passed} passed, ${h1.failed} failed — ${h1.assertions.join(', ')}`);
  console.log(`H2: ${h2.passed} passed, ${h2.failed} failed — ${h2.assertions.join(', ')}`);

  // Write evidence
  const attemptTs = evidence.startedUtc.replace(/[:.]/g, '-').slice(0, 19);
  const evidenceFile = `body-evidence-${sourceHead.slice(0, 8)}-${attemptTs}.json`;
  evidence.evidenceFile = evidenceFile;
  await writeFile(path.join(artifacts, evidenceFile), JSON.stringify(evidence, null, 2) + '\n');
  console.log(`\nEvidence written to .acceptance-artifacts/drg921-body/${evidenceFile}`);
}

// --- Teardown ---
async function teardown() {
  console.log('\n--- Teardown ---');
  killAll();
  issuerServer.close();

  // Nx daemon check — scoped to this worktree only (NX_DAEMON=false means we don't start one)
  try {
    const nxCheck = execSync(`pgrep -af 'nx.*daemon' | grep '${root}' || true`, { encoding: 'utf8' }).trim();
    evidence.nxDaemonCheck = nxCheck || 'none-scoped-to-worktree';
    if (nxCheck) console.log(`Nx daemon scoped to worktree: ${nxCheck}`);
  } catch {
    evidence.nxDaemonCheck = 'check-failed';
  }

  // Docker cleanup
  try {
    execSync('docker compose -f docker-compose.drg921body.yml -p drg921body down -v', { cwd: root, stdio: 'inherit' });
  } catch {}

  // PID verification: check all children are actually dead
  const pidStatus = [];
  for (const { label, child } of children) {
    try {
      process.kill(child.pid, 0);
      pidStatus.push({ label, pid: child.pid, alive: true });
      try { process.kill(-child.pid, 'SIGKILL'); } catch {}
    } catch {
      pidStatus.push({ label, pid: child.pid, alive: false });
    }
  }

  // Port verification
  const postCheck = execSync("ss -tlnp | grep -E '19999|29092|28999|25432|26379|28080|28087' || true", { encoding: 'utf8' }).trim();
  let gitStatusEnd = '';
  try { gitStatusEnd = execSync('git status --porcelain', { cwd: root, encoding: 'utf8' }).trim(); } catch {}
  evidence.gitStatusEnd = gitStatusEnd;
  evidence.teardown = {
    portsCleared: !postCheck,
    remainingPorts: postCheck || 'none',
    pidStatus,
    teardownUtc: new Date().toISOString(),
  };
  if (postCheck) {
    console.warn(`WARNING: ports still bound after teardown:\n${postCheck}`);
  } else {
    console.log('All 7 ports verified free.');
  }
  console.log(`PID status: ${pidStatus.map(p => `${p.label}:${p.alive ? 'ALIVE' : 'dead'}`).join(', ')}`);

  // Rewrite evidence with teardown
  try {
    const f = evidence.evidenceFile || `body-evidence-${sourceHead.slice(0, 8)}.json`;
    await writeFile(path.join(artifacts, f), JSON.stringify(evidence, null, 2) + '\n');
  } catch {}
}

try {
  await main();
} catch (err) {
  console.error(`\nFATAL: ${err.message}`);
  if (fixture) {
    for (const ep of endpoints()) {
      for (const callerName of Object.keys(callers)) {
        const entryId = `${ep.id}.${callerName}`;
        if (!evidence.entries.find(e => e.id === entryId)) {
          evidence.entries.push({ id: entryId, endpoint: `GET ${ep.path}`, caller: callerName, expected: null, actual: null, status: 'BLOCKED', detail: err.message, body: null });
          evidence.blocked++;
        }
      }
    }
  }
} finally {
  await teardown();
}

if (evidence.failed > 0 || evidence.blocked > 0) process.exitCode = 1;
if (evidence.hypotheses.h1?.failed > 0 || evidence.hypotheses.h2?.failed > 0) process.exitCode = 1;
