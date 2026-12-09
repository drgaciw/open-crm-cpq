/**
 * DRG-921 AC-7 browser companion: Playwright 403 UX through the full chain.
 * Frontend (24200) → Gateway (28080) → CAM (28087) with synthetic bearer injection.
 * Separate from the 42-case API matrix — this is browser-tier evidence only.
 *
 * Assertions per approved plan (B6):
 *   denied caller: role="status" visible (not role="alert"), lock icon, "InstalledBase.Read" text
 *   authorized caller: table[aria-label="Assets"] with seeded row, no denied/error state
 *   anonymous via gateway: 401
 *   disabled route via gateway: fails closed (non-CAM route → dead 19999)
 */
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { createHash, generateKeyPairSync, randomBytes, sign } from 'node:crypto';
import { spawn, execSync } from 'node:child_process';
import { mkdir, writeFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const root = path.resolve(fileURLToPath(new URL('../..', import.meta.url)));
const artifacts = path.join(root, '.acceptance-artifacts', 'drg921');
const sourceHead = execSync('git rev-parse HEAD', { cwd: root, encoding: 'utf8' }).trim();

// --- JAVA_HOME resolution ---
const JAVA_HOME = (() => {
  try {
    return execSync('readlink -f $(which java)', { encoding: 'utf8' }).trim().replace(/\/bin\/java$/, '');
  } catch { return ''; }
})();

// --- C1+C3: sanitized child env ---
function buildChildEnv(extras = {}) {
  const env = { ...process.env };
  for (const key of Object.keys(env)) {
    if (/^AZURE_/i.test(key) || /^OPENCRM_SECURITY_CLIENT_FEDERATED/i.test(key)
      || /^OPENCRM_GATEWAY_LOGIN_/i.test(key) || /^OPENCRM_ENV$/i.test(key)
      || /^JEV_/i.test(key) || /^SPRING_PROFILES_ACTIVE$/i.test(key)
      || /_URI$/i.test(key) || /^KAFKA_BOOTSTRAP_SERVERS$/i.test(key)
      || /^DB_/i.test(key) || /^REDIS_/i.test(key)
      || /^SPRING_DATA_REDIS_/i.test(key) || /^SPRING_DATASOURCE_/i.test(key)) {
      delete env[key];
    }
  }
  if (JAVA_HOME) env.JAVA_HOME = JAVA_HOME;
  return { ...env, ...extras };
}

// Record sanitized env key names (not values) for evidence
const sanitizedEnvKeys = Object.keys(buildChildEnv()).sort();

// --- Synthetic JWT issuer ---
const issuerUrl = 'http://127.0.0.1:28999/drg921-tenant/v2.0';
const audience = 'api://opencrm-api';
const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const jwk = { ...publicKey.export({ format: 'jwk' }), kid: 'drg921-ac7-browser', use: 'sig', alg: 'RS256' };
let fixtureJwksReads = 0;

const issuerServer = createServer((req, res) => {
  res.setHeader('Content-Type', 'application/json');
  if (req.url === '/jwks' && req.method === 'GET') {
    fixtureJwksReads++;
    res.end(JSON.stringify({ keys: [jwk] }));
    return;
  }
  if (req.url === '/drg921-tenant/v2.0/.well-known/openid-configuration' && req.method === 'GET') {
    res.end(JSON.stringify({ issuer: issuerUrl, jwks_uri: 'http://127.0.0.1:28999/jwks' }));
    return;
  }
  res.statusCode = 404;
  res.end('{}');
});

function jwt(claims = {}) {
  const now = Math.floor(Date.now() / 1000);
  const parts = [
    Buffer.from(JSON.stringify({ alg: 'RS256', typ: 'JWT', kid: jwk.kid })).toString('base64url'),
    Buffer.from(JSON.stringify({ iss: issuerUrl, aud: audience, iat: now, nbf: now - 5, exp: now + 3600, ...claims })).toString('base64url'),
  ];
  return `${parts.join('.')}.${sign('RSA-SHA256', Buffer.from(parts.join('.')), privateKey).toString('base64url')}`;
}

const tenantA = '11111111-1111-4111-8111-111111111111';
const callers = {
  'authorized-reader': () => jwt({ sub: 'reader-01', oid: 'reader-01', tid: tenantA, scp: 'access_as_user', roles: ['InstalledBase.Read'] }),
  'no-role-seller': () => jwt({ sub: 'seller-01', oid: 'seller-01', tid: tenantA, scp: 'access_as_user', roles: ['CPQ.User'] }),
};

// --- Evidence ---
const evidence = {
  runner: 'drg921-ac7-browser',
  sourceHead,
  sourceHeadVerifiedUtc: new Date().toISOString(),
  jarSha256: null,
  gatewaySha256: null,
  startedUtc: new Date().toISOString(),
  completedUtc: null,
  browserTier: 'attempted',
  browserAssertions: {
    deniedApiStatus: null,
    deniedCallerRoleStatus: null,
    deniedCallerNoRoleAlert: null,
    deniedCallerLockIcon: null,
    authorizedApiStatus: null,
    authorizedCallerTable: null,
    authorizedCallerSeededRow: null,
    authorizedCallerNoRoleStatus: null,
    authorizedCallerNoRoleAlert: null,
    alertsOutsideComponent: [],
    anonymousGateway401: null,
    disabledRouteFailsClosed: null,
  },
  startupLogs: { cam: [], gateway: [] },
  profiles: { cam: null, gateway: null },
  launchArgv: { cam: null, gateway: null },
  sanitizedEnvKeys,
  sentinelPortChecks: { preflight: null, midRun: null, teardown: null },
  kafkaGuard: null,
  fixture: null,
  fixtureJwksReads: 0,
  teardown: null,
  knownGaps: [
    'Entra browser authorization-code/PKCE/session login (gateway runs bearer-lane only)',
    'Only /assets route tested; other frontend routes not exercised',
  ],
};

// --- Process management ---
const children = [];
function launchProcess(label, command, args, opts = {}) {
  return new Promise((resolve, reject) => {
    const logLines = [];
    console.log(`Starting ${label}...`);
    const child = spawn(command, args, {
      cwd: opts.cwd || root,
      env: opts.env || buildChildEnv(),
      stdio: ['ignore', 'pipe', 'pipe'],
    });
    children.push({ label, child });
    let resolved = false;
    const readyPattern = opts.readyPattern || /Started .* in/;
    const failPattern = opts.failPattern;
    const onData = (data) => {
      for (const line of data.toString().split('\n')) {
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
      if (!resolved) { resolved = true; clearTimeout(timer); reject(new Error(`${label} exited ${code}`)); }
    });
    const timer = setTimeout(() => {
      if (!resolved) { resolved = true; reject(new Error(`${label} timeout 180s`)); }
    }, 180000);
  });
}

function killAll() {
  for (const { label, child } of children.reverse()) {
    try {
      console.log(`Stopping ${label} (pid ${child.pid})...`);
      // Kill the entire process tree via negative PGID
      try { process.kill(-child.pid, 'SIGTERM'); } catch {}
      child.kill('SIGTERM');
    } catch {}
  }
  // Wait briefly for processes to exit
  try { execSync('sleep 2'); } catch {}
  // Verify owned children are gone
  for (const { label, child } of children) {
    try {
      process.kill(child.pid, 0); // Check if alive
      console.log(`  ${label} (pid ${child.pid}) still alive, sending SIGKILL...`);
      try { process.kill(-child.pid, 'SIGKILL'); } catch {}
      child.kill('SIGKILL');
    } catch {} // Already dead — good
  }
}

// --- Infrastructure ---
async function startInfra() {
  const compose = `services:
  postgres:
    image: postgres:16-alpine
    container_name: drg921-postgres
    environment:
      POSTGRES_USER: drg921
      POSTGRES_PASSWORD: drg921local
      POSTGRES_DB: opencrm_drg921
    ports: ["127.0.0.1:25432:5432"]
    volumes: [drg921_pgdata:/var/lib/postgresql/data]
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U drg921"]
      interval: 5s
      timeout: 3s
      retries: 10
    networks: [drg921]
  redis:
    image: redis:8-alpine
    container_name: drg921-redis
    ports: ["127.0.0.1:26379:6379"]
    healthcheck:
      test: ["CMD", "redis-cli", "ping"]
      interval: 5s
      timeout: 3s
      retries: 10
    networks: [drg921]
volumes:
  drg921_pgdata:
networks:
  drg921:
    name: drg921-network`;
  await writeFile(path.join(root, 'docker-compose.drg921.yml'), compose + '\n');
  console.log('Starting Postgres + Redis...');
  execSync('docker compose -f docker-compose.drg921.yml -p drg921 up -d --wait', { cwd: root, stdio: 'inherit' });
  console.log('Infra ready.');
}

// --- Seed ---
async function seedData() {
  const accountId = randomBytes(16).toString('hex').replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, '$1-$2-$3-$4-$5');
  const activeAssetId = randomBytes(16).toString('hex').replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, '$1-$2-$3-$4-$5');
  const terminatedAssetId = randomBytes(16).toString('hex').replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, '$1-$2-$3-$4-$5');
  const subUuid = randomBytes(16).toString('hex').replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, '$1-$2-$3-$4-$5');
  const effectiveStart = '2025-01-01';
  const effectiveEnd = '2027-12-31';
  const productRef = 'DRG921-BROWSER-PRODUCT';
  const fixture = { accountId, activeAssetId, terminatedAssetId, subUuid, effectiveStart, effectiveEnd, productRef };

  const sql = `
SET search_path TO contract;
INSERT INTO subscriptions (uuid, subscription_number, customer_id, quote_id, status, plan_name, start_date, end_date, mrr, arr, currency_code, tenant_id, created_at, version)
VALUES ('${subUuid}', 'DRG921-BSUB-001', '${accountId}', 'DRG921-BQ-001', 'ACTIVE', 'Browser Test', '${effectiveStart}', '${effectiveEnd}', 100.00, 1200.00, 'USD', '${tenantA}', NOW(), 0);
INSERT INTO assets (uuid, account_id, contract_line_id, subscription_id, product_ref, quantity, status, effective_start, effective_end, created_at, version)
VALUES ('${activeAssetId}', '${accountId}', 'DRG921-BCL-001', (SELECT id FROM subscriptions WHERE uuid='${subUuid}'), '${productRef}', 10, 'ACTIVE', '${effectiveStart}', '${effectiveEnd}', NOW(), 0);
INSERT INTO assets (uuid, account_id, contract_line_id, subscription_id, product_ref, quantity, status, effective_start, effective_end, created_at, version)
VALUES ('${terminatedAssetId}', '${accountId}', 'DRG921-BCL-002', (SELECT id FROM subscriptions WHERE uuid='${subUuid}'), 'DRG921-BROWSER-PRODUCT-B', 5, 'TERMINATED', '${effectiveStart}', '2026-06-15', NOW(), 0);
INSERT INTO asset_history (event_id, asset_id, account_id, event_type, effective_date, effective_end, contract_line_id, subscription_id, product_ref, quantity, applied_order)
VALUES ('${randomBytes(16).toString('hex').replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, '$1-$2-$3-$4-$5')}', '${activeAssetId}', '${accountId}', 'CREATED', '${effectiveStart}', '${effectiveEnd}', 'DRG921-BCL-001', (SELECT id FROM subscriptions WHERE uuid='${subUuid}'), '${productRef}', 10, 1);
`;
  const seedFile = path.join(artifacts, 'browser-seed.sql');
  await writeFile(seedFile, sql);
  execSync(`cat "${seedFile}" | docker exec -i drg921-postgres psql -U drg921 -d opencrm_drg921`, { stdio: 'inherit', shell: true });
  evidence.fixture = fixture;
  console.log(`Seed done. Product ref: ${productRef}`);
  return fixture;
}

// --- Main ---
async function main() {
  console.log(`\n=== DRG-921 AC-7 Browser Companion ===`);
  console.log(`Source HEAD: ${sourceHead}`);
  console.log(`Timestamp: ${evidence.startedUtc}\n`);

  await mkdir(artifacts, { recursive: true });

  // C2 preflight
  const preflight = execSync("ss -tlnp | grep -E '19999|29092|28999|25432|26379|28080|28087|24200' || true", { encoding: 'utf8' }).trim();
  if (preflight) { throw new Error(`ABORT: ports bound:\n${preflight}`); }
  evidence.sentinelPortChecks.preflight = 'PASS: all 8 ports clear';
  console.log('Preflight: 8 ports clear.');

  // Start issuer
  await new Promise(r => issuerServer.listen(28999, '127.0.0.1', r));
  console.log('Issuer on 28999.');

  // Start infra
  await startInfra();

  // Java check
  const javaVer = execSync('java -version 2>&1 | head -1', { env: buildChildEnv(), encoding: 'utf8' }).trim();
  console.log(`Java: ${javaVer}`);

  // Build jars (reuse cached if same SHA)
  console.log('\nBuilding CAM jar...');
  execSync('./mvnw -pl services/contract-asset-management -am -DskipTests package -q', {
    cwd: path.join(root, 'backend'), env: buildChildEnv(), stdio: 'inherit', timeout: 300000,
  });
  evidence.jarSha256 = execSync('sha256sum services/contract-asset-management/target/*.jar', {
    cwd: path.join(root, 'backend'), encoding: 'utf8' }).trim().split(/\s+/)[0];

  console.log('Building gateway jar...');
  execSync('./mvnw -pl services/gateway-service -am -DskipTests package -q', {
    cwd: path.join(root, 'backend'), env: buildChildEnv(), stdio: 'inherit', timeout: 300000,
  });
  evidence.gatewaySha256 = execSync('sha256sum services/gateway-service/target/*.jar', {
    cwd: path.join(root, 'backend'), encoding: 'utf8' }).trim().split(/\s+/)[0];

  console.log(`CAM SHA: ${evidence.jarSha256}`);
  console.log(`GW  SHA: ${evidence.gatewaySha256}`);

  // --- Launch CAM ---
  const camJar = execSync('ls services/contract-asset-management/target/*.jar', {
    cwd: path.join(root, 'backend'), encoding: 'utf8' }).trim();
  const camArgs = ['-jar', camJar,
    '--server.port=28087', '--server.address=127.0.0.1',
    '--spring.profiles.active=test',
    '--spring.datasource.url=jdbc:postgresql://127.0.0.1:25432/opencrm_drg921?currentSchema=contract',
    '--spring.datasource.username=drg921', '--spring.datasource.password=drg921local',
    '--spring.jpa.hibernate.ddl-auto=validate',
    '--spring.flyway.enabled=true', '--spring.flyway.default-schema=contract', '--spring.flyway.schemas=contract',
    '--spring.kafka.bootstrap-servers=127.0.0.1:29092', '--spring.kafka.listener.auto-startup=false',
    '--opencrm.security.mode=jwt',
    `--opencrm.security.jwt.issuer-uri=${issuerUrl}`,
    '--opencrm.security.jwt.jwk-set-uri=http://127.0.0.1:28999/jwks',
    `--opencrm.security.jwt.audiences=${audience}`,
    '--opencrm.erp-sync.enabled=false',
  ];
  evidence.launchArgv.cam = ['java', ...camArgs];
  const { logLines: camLog } = await launchProcess('CAM', 'java', camArgs, { cwd: path.join(root, 'backend') });

  // Persist first 50 safe startup lines
  evidence.startupLogs.cam = camLog.slice(0, 50).map(l => l.replace(/password\S*/gi, '***'));
  const camProfileLine = camLog.find(l => /active profile|profile is active|falling back.*default|profiles.*active|no.*profile/i.test(l));
  evidence.profiles.cam = camProfileLine || 'line not captured in first N lines';

  // B2 Kafka guard
  const kafkaJoin = camLog.some(l => /group.?join|consumer.*contract-asset-management/i.test(l));
  if (kafkaJoin) { throw new Error('ABORT: Kafka group join detected in CAM startup'); }
  evidence.kafkaGuard = 'PASS: no group-join in CAM startup';
  console.log(`CAM ready. Profile: ${evidence.profiles.cam}`);

  // --- Seed ---
  const fixture = await seedData();

  // --- Launch Gateway (default profile per C1) ---
  const gwJar = execSync('ls services/gateway-service/target/*.jar', {
    cwd: path.join(root, 'backend'), encoding: 'utf8' }).trim();
  const gwArgs = ['-jar', gwJar,
    '--server.port=28080', '--server.address=127.0.0.1',
    '--spring.data.redis.host=127.0.0.1', '--spring.data.redis.port=26379',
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
  ];
  evidence.launchArgv.gateway = ['java', ...gwArgs];
  const { logLines: gwLog } = await launchProcess('Gateway', 'java', gwArgs, { cwd: path.join(root, 'backend') });

  evidence.startupLogs.gateway = gwLog.slice(0, 50).map(l => l.replace(/password\S*/gi, '***'));
  const gwProfileLine = gwLog.find(l => /active profile|profile is active|falling back.*default|profiles.*active|no.*profile/i.test(l));
  evidence.profiles.gateway = gwProfileLine || 'line not captured in first N lines';

  // C1 dev guard
  if (gwLog.some(l => /opencrm\.security\.mode=dev|permits every request without authentication/i.test(l))) {
    throw new Error('ABORT: gateway in dev mode — opencrm.security.mode=dev or permits-all detected');
  }

  // C2 mid-run sentinel check
  const midCheck = execSync("ss -tlnp | grep -E '19999|29092' || true", { encoding: 'utf8' }).trim();
  if (midCheck) { throw new Error(`ABORT: sentinel ports bound:\n${midCheck}`); }
  evidence.sentinelPortChecks.midRun = 'PASS: 19999 and 29092 unbound';
  console.log(`Gateway ready. Profile: ${evidence.profiles.gateway}. Sentinels clear.`);

  // --- Verify gateway: anonymous 401 and disabled route ---
  console.log('\n--- Gateway verification ---');

  // Anonymous GET through gateway → CAM → 401
  try {
    const anonRes = await fetch('http://127.0.0.1:28080/api/v1/assets?accountId=x', {
      headers: { Accept: 'application/json' }, signal: AbortSignal.timeout(10000),
    });
    evidence.browserAssertions.anonymousGateway401 = anonRes.status === 401
      ? `PASS: HTTP ${anonRes.status}` : `FAIL: expected 401, got ${anonRes.status}`;
    console.log(`  Anonymous via gateway: ${evidence.browserAssertions.anonymousGateway401}`);
  } catch (err) {
    evidence.browserAssertions.anonymousGateway401 = `BLOCKED: ${err.message}`;
  }

  // Non-CAM route (CRM → dead 19999) → must fail
  try {
    const deadRes = await fetch('http://127.0.0.1:28080/api/v1/organizations', {
      headers: { Accept: 'application/json', Authorization: `Bearer ${callers['authorized-reader']()}` },
      signal: AbortSignal.timeout(10000),
    });
    evidence.browserAssertions.disabledRouteFailsClosed = deadRes.status >= 500
      ? `PASS: HTTP ${deadRes.status} (dead route)` : `UNEXPECTED: HTTP ${deadRes.status}`;
    console.log(`  Disabled route: ${evidence.browserAssertions.disabledRouteFailsClosed}`);
  } catch (err) {
    evidence.browserAssertions.disabledRouteFailsClosed = `PASS (connection refused): ${err.message}`;
    console.log(`  Disabled route: PASS (connection refused to dead port)`);
  }

  // --- Launch Angular dev server (HTTP readiness, not log regex) ---
  const proxyConf = path.join(artifacts, 'proxy.conf.json');
  await writeFile(proxyConf, JSON.stringify({
    '/api': { target: 'http://127.0.0.1:28080', secure: false, changeOrigin: true },
  }, null, 2) + '\n');

  console.log('Starting Angular...');
  const ngChild = spawn('npx', [
    'nx', 'serve', 'crm', '--port=24200', '--host=127.0.0.1', `--proxyConfig=${proxyConf}`,
  ], {
    cwd: path.join(root, 'frontend'),
    env: buildChildEnv(),
    stdio: ['ignore', 'pipe', 'pipe'],
    detached: false,
  });
  children.push({ label: 'Angular', child: ngChild });
  ngChild.stdout.on('data', () => {});
  ngChild.stderr.on('data', () => {});

  // HTTP readiness poll: wait up to 180s for 24200 to respond
  const ngStart = Date.now();
  let ngReady = false;
  while (Date.now() - ngStart < 180000) {
    try {
      const res = await fetch('http://127.0.0.1:24200/', { signal: AbortSignal.timeout(3000) });
      if (res.ok || res.status < 500) { ngReady = true; break; }
    } catch {}
    await new Promise(r => setTimeout(r, 3000));
  }
  if (!ngReady) throw new Error('Angular HTTP readiness timeout 180s');
  if (!ngChild.pid || ngChild.exitCode !== null) throw new Error('Angular process exited unexpectedly');
  console.log(`Angular dev server ready on 24200 (${Math.round((Date.now() - ngStart) / 1000)}s).`);

  // --- Playwright browser assertions ---
  console.log('\n--- Browser assertions ---');
  const require = createRequire(path.join(root, 'frontend', 'package.json'));
  const { chromium } = require('playwright');
  const browser = await chromium.launch({ headless: true });

  try {
    // Test 1: denied caller (no-role-seller)
    console.log('\n[Denied caller: no-role-seller]');
    const deniedPage = await browser.newPage({ viewport: { width: 1440, height: 900 } });
    deniedPage.setDefaultTimeout(20000);
    let deniedApiStatus = null;
    await deniedPage.route('**/api/**', async route => {
      const headers = { ...route.request().headers(), Authorization: `Bearer ${callers['no-role-seller']()}` };
      const res = await route.fetch({ headers });
      if (route.request().url().includes('/api/v1/assets')) deniedApiStatus = res.status();
      await route.fulfill({ response: res });
    });
    await deniedPage.goto('http://127.0.0.1:24200/assets');
    const deniedComponent = deniedPage.locator('cpq-asset-list');
    await deniedComponent.waitFor({ timeout: 20000 });

    // Wait for the denied state to render
    const roleStatus = deniedComponent.locator('[role="status"]');
    await roleStatus.waitFor({ timeout: 15000 });

    evidence.browserAssertions.deniedApiStatus = deniedApiStatus != null
      ? (deniedApiStatus === 403 ? `PASS: ${deniedApiStatus}` : `FAIL: expected 403, got ${deniedApiStatus}`)
      : 'not captured';
    console.log(`  API status: ${evidence.browserAssertions.deniedApiStatus}`);

    // B6: role="status" visible, contains "InstalledBase.Read"
    const statusVisible = await roleStatus.isVisible();
    const statusText = await roleStatus.textContent();
    evidence.browserAssertions.deniedCallerRoleStatus = statusVisible && statusText.includes('InstalledBase.Read')
      ? `PASS: visible, contains "InstalledBase.Read"` : `FAIL: visible=${statusVisible}, text="${statusText}"`;
    console.log(`  role="status": ${evidence.browserAssertions.deniedCallerRoleStatus}`);

    // B6: no role="alert" inside component
    const alertCount = await deniedComponent.locator('[role="alert"]').count();
    evidence.browserAssertions.deniedCallerNoRoleAlert = alertCount === 0
      ? 'PASS: 0 alert elements' : `FAIL: ${alertCount} alert elements`;
    console.log(`  role="alert": ${evidence.browserAssertions.deniedCallerNoRoleAlert}`);

    // Lock icon
    const lockVisible = await deniedComponent.locator('mat-icon:has-text("lock")').isVisible();
    evidence.browserAssertions.deniedCallerLockIcon = lockVisible ? 'PASS: visible' : 'FAIL: not visible';
    console.log(`  Lock icon: ${evidence.browserAssertions.deniedCallerLockIcon}`);

    // Alerts outside component
    const outsideAlerts = await deniedPage.locator('[role="alert"]').allTextContents();
    evidence.browserAssertions.alertsOutsideComponent = outsideAlerts;
    if (outsideAlerts.length) console.log(`  Alerts outside component: ${outsideAlerts.length}`);

    await deniedPage.screenshot({ path: path.join(artifacts, 'browser-denied.png'), fullPage: true });
    await deniedPage.close();

    // Test 2: authorized caller (authorized-reader)
    console.log('\n[Authorized caller: authorized-reader]');
    const authPage = await browser.newPage({ viewport: { width: 1440, height: 900 } });
    authPage.setDefaultTimeout(20000);
    let authApiStatus = null;
    await authPage.route('**/api/**', async route => {
      const headers = { ...route.request().headers(), Authorization: `Bearer ${callers['authorized-reader']()}` };
      const res = await route.fetch({ headers });
      if (route.request().url().includes('/api/v1/assets')) authApiStatus = res.status();
      await route.fulfill({ response: res });
    });
    await authPage.goto('http://127.0.0.1:24200/assets');
    const authComponent = authPage.locator('cpq-asset-list');
    await authComponent.waitFor({ timeout: 20000 });

    // Wait for table to appear
    const table = authComponent.locator('table[aria-label="Assets"]');
    await table.waitFor({ timeout: 15000 });

    evidence.browserAssertions.authorizedApiStatus = authApiStatus != null
      ? (authApiStatus === 200 ? `PASS: ${authApiStatus}` : `FAIL: expected 200, got ${authApiStatus}`)
      : 'not captured';
    console.log(`  API status: ${evidence.browserAssertions.authorizedApiStatus}`);

    // Table visible
    const tableVisible = await table.isVisible();
    evidence.browserAssertions.authorizedCallerTable = tableVisible ? 'PASS: visible' : 'FAIL: not visible';
    console.log(`  Table: ${evidence.browserAssertions.authorizedCallerTable}`);

    // Seeded row: at least 1 row, and contains the seeded product ref
    const rows = authComponent.locator('table[aria-label="Assets"] tbody tr');
    const rowCount = await rows.count();
    const allRowText = await rows.allTextContents();
    const hasSeededProduct = allRowText.some(t => t.includes(fixture.productRef));
    evidence.browserAssertions.authorizedCallerSeededRow = rowCount >= 1 && hasSeededProduct
      ? `PASS: ${rowCount} rows, seeded "${fixture.productRef}" found`
      : `FAIL: ${rowCount} rows, seeded product ${hasSeededProduct ? 'found' : 'NOT found'}`;
    console.log(`  Seeded row: ${evidence.browserAssertions.authorizedCallerSeededRow}`);

    // No denied/error state
    const authRoleStatus = await authComponent.locator('[role="status"]').count();
    evidence.browserAssertions.authorizedCallerNoRoleStatus = authRoleStatus === 0
      ? 'PASS: 0 status elements' : `FAIL: ${authRoleStatus} status elements`;
    const authRoleAlert = await authComponent.locator('[role="alert"]').count();
    evidence.browserAssertions.authorizedCallerNoRoleAlert = authRoleAlert === 0
      ? 'PASS: 0 alert elements' : `FAIL: ${authRoleAlert} alert elements`;
    console.log(`  No denied: ${evidence.browserAssertions.authorizedCallerNoRoleStatus}`);
    console.log(`  No alert: ${evidence.browserAssertions.authorizedCallerNoRoleAlert}`);

    await authPage.screenshot({ path: path.join(artifacts, 'browser-authorized.png'), fullPage: true });
    await authPage.close();

    evidence.browserTier = 'completed';
  } catch (err) {
    console.error(`Browser error: ${err.message}`);
    evidence.browserTier = 'partial';
    evidence.browserError = err.message;
  } finally {
    await browser.close();
  }

  // --- Write evidence ---
  evidence.fixtureJwksReads = fixtureJwksReads;
  evidence.completedUtc = new Date().toISOString();
  evidence.scriptSha256 = execSync(`sha256sum scripts/verification/drg921-ac7-browser-acceptance.mjs`, {
    cwd: root, encoding: 'utf8' }).trim().split(/\s+/)[0];

  const ts = evidence.startedUtc.replace(/[:.]/g, '-').slice(0, 19);
  const evidenceFile = `browser-evidence-${sourceHead.slice(0, 8)}-${ts}.json`;
  evidence.evidenceFile = evidenceFile;
  await writeFile(path.join(artifacts, evidenceFile), JSON.stringify(evidence, null, 2) + '\n');

  // Summary
  const checks = evidence.browserAssertions;
  const passCount = Object.values(checks).filter(v => typeof v === 'string' && v.startsWith('PASS')).length;
  const totalChecks = Object.keys(checks).filter(k => typeof checks[k] === 'string').length;
  console.log(`\n--- Browser Results: ${passCount}/${totalChecks} assertions passed ---`);
  console.log(`Evidence: .acceptance-artifacts/drg921/${evidenceFile}`);
}

async function teardown() {
  console.log('\n--- Teardown ---');
  killAll();
  issuerServer.close();
  try { execSync('docker compose -f docker-compose.drg921.yml -p drg921 down -v', { cwd: root, stdio: 'inherit' }); } catch {}
  const postCheck = execSync("ss -tlnp | grep -E '19999|29092|28999|25432|26379|28080|28087|24200' || true", { encoding: 'utf8' }).trim();
  evidence.sentinelPortChecks.teardown = !postCheck ? 'PASS: all 8 ports free' : `WARN: ${postCheck}`;
  evidence.teardown = { portsCleared: !postCheck, teardownUtc: new Date().toISOString() };
  if (!postCheck) console.log('All 8 ports free.');
  else console.warn(`Ports still bound: ${postCheck}`);
  try {
    const f = evidence.evidenceFile || `browser-evidence-${sourceHead.slice(0, 8)}.json`;
    await writeFile(path.join(artifacts, f), JSON.stringify(evidence, null, 2) + '\n');
  } catch {}
}

try { await main(); } catch (err) {
  console.error(`FATAL: ${err.message}`);
  evidence.browserTier = 'blocked';
  evidence.browserError = err.message;
} finally {
  await teardown();
}

if (evidence.browserTier !== 'completed') process.exitCode = 1;
