/**
 * DRG-921 AC-7 acceptance run: 42-case read-only matrix + browser 403 UX.
 * Isolated stack: Synthetic JWT (28999) → Frontend (24200) → Gateway (28080) → CAM (28087).
 * No shared services, no Kafka, no Entra login. Bearer-lane only.
 */
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { createHash, generateKeyPairSync, randomBytes, sign } from 'node:crypto';
import { spawn, execSync } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const root = path.resolve(fileURLToPath(new URL('../..', import.meta.url)));
const artifacts = path.join(root, '.acceptance-artifacts', 'drg921');
const sourceHead = execSync('git rev-parse HEAD', { cwd: root, encoding: 'utf8' }).trim();

// --- Synthetic JWT issuer ---
const issuerUrl = 'http://127.0.0.1:28999/drg921-tenant/v2.0';
const audience = 'api://opencrm-api';
const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const jwk = { ...publicKey.export({ format: 'jwk' }), kid: 'drg921-ac7', use: 'sig', alg: 'RS256' };

let fixtureJwksReads = 0;
const issuerServer = createServer((req, res) => {
  res.setHeader('Content-Type', 'application/json');
  if (req.url === '/jwks' && req.method === 'GET') {
    fixtureJwksReads++;
    res.end(JSON.stringify({ keys: [jwk] }));
    return;
  }
  if (req.url === '/drg921-tenant/v2.0/.well-known/openid-configuration' && req.method === 'GET') {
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
  'no-role-seller': () => jwt({ sub: 'seller-01', oid: 'seller-01', tid: tenantA, scp: 'access_as_user', roles: ['CPQ.User'] }),
  'no-scp': () => jwt({ sub: 'noscp-01', oid: 'noscp-01', tid: tenantA, roles: ['InstalledBase.Read'] }),
  'bad-tid': () => jwt({ sub: 'badtid-01', oid: 'badtid-01', tid: 'not-a-uuid', scp: 'access_as_user', roles: ['InstalledBase.Read'] }),
  'second-tenant': () => jwt({ sub: 'tenant2-01', oid: 'tenant2-01', tid: tenantB, scp: 'access_as_user', roles: ['InstalledBase.Read'] }),
  'anonymous': null,
};

// --- Evidence artifact ---
const evidence = {
  runner: 'drg921-ac7-cam-read',
  sourceHead,
  sourceHeadVerifiedUtc: new Date().toISOString(),
  jarSha256: null,
  gatewaySha256: null,
  startedUtc: new Date().toISOString(),
  completedUtc: null,
  totalCases: 42,
  passed: 0,
  failed: 0,
  blocked: 0,
  entries: [],
  fixtureJwksReads: 0,
  apiBaseUrl: 'http://127.0.0.1:28087',
  label: 'local',
  browserTier: 'not-run',
  browserAssertions: {
    deniedApiStatus: 'not-run: Playwright leg is a separate companion script',
    deniedCallerRoleStatus: 'not-run',
    deniedCallerNoRoleAlert: 'not-run',
    deniedCallerLockIcon: 'not-run',
    authorizedApiStatus: 'not-run',
    authorizedCallerTable: 'not-run',
    authorizedCallerSeededRow: 'not-run',
    alertsOutsideComponent: 'not-run',
  },
  knownGaps: [
    'Entra browser authorization-code/PKCE/session login (gateway runs bearer-lane only)',
    'Kafka event-driven asset creation path',
    'Actual customer notification',
    'CAM scheduled jobs (ramp, renewal, lifecycle due) run against isolated DB',
  ],
  fixture: null,
  teardown: null,
};

// --- C1+C3: Build sanitized child env ---
const JAVA_HOME = (() => {
  try {
    const javaBin = execSync('readlink -f $(which java)', { encoding: 'utf8' }).trim();
    return javaBin.replace(/\/bin\/java$/, '');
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
  return { ...env, ...extras };
}

// --- Endpoints ---
const camBase = 'http://127.0.0.1:28087';
let fixture;

function endpoints() {
  const a = encodeURIComponent(fixture.accountId);
  const numId = fixture.activeNumericId;
  const tid = fixture.terminatedAssetId;
  return [
    { id: 'E1', path: `/api/v1/assets?accountId=${a}`, label: 'list' },
    { id: 'E2', path: `/api/v1/assets/${numId}`, label: 'get' },
    { id: 'E3', path: `/api/v1/assets/${tid}/history`, label: 'history' },
    { id: 'E4', path: `/api/v1/assets/${tid}/supersede-chain`, label: 'chain' },
    { id: 'E5', path: `/api/v1/assets?accountId=${a}&asOf=${fixture.asOf}`, label: 'asOf' },
    { id: 'E6', path: `/api/v1/assets/reports/upcoming-renewals?accountId=${a}&windowStart=${fixture.asOf}&windowEnd=${fixture.effectiveEnd}`, label: 'renewals' },
    { id: 'E7', path: `/api/v1/assets/reports/churn?accountId=${a}&periodStart=${fixture.periodStart}&periodEnd=${fixture.asOf}`, label: 'churn' },
  ];
}

// Expected status per caller per endpoint
const expected = {
  'authorized-reader': [200, 200, 200, 200, 200, 200, 200],
  'no-role-seller':    [403, 403, 403, 403, 403, 403, 403],
  'no-scp':            [403, 403, 403, 403, 403, 403, 403],
  'bad-tid':           [200, 404, 404, 404, 200, 200, 200],
  'second-tenant':     [200, 404, 404, 404, 200, 200, 200],
  'anonymous':         [401, 401, 401, 401, 401, 401, 401],
};

// --- Test execution ---
async function runCase(ep, callerName, expectedStatus) {
  const entryId = `${ep.id}.${callerName}`;
  const entry = { id: entryId, endpoint: `GET ${ep.path}`, caller: callerName, expected: expectedStatus, actual: null, status: 'PENDING', detail: '' };
  try {
    const headers = { Accept: 'application/json' };
    if (callerName !== 'anonymous') {
      headers.Authorization = `Bearer ${callers[callerName]()}`;
    }
    const res = await fetch(camBase + ep.path, {
      headers, redirect: 'error', signal: AbortSignal.timeout(15000),
    });
    entry.actual = res.status;
    if (res.status === expectedStatus) {
      entry.status = 'PASS';
      entry.detail = `HTTP ${res.status} as expected`;
      evidence.passed++;
    } else {
      entry.status = 'FAIL';
      entry.detail = `Expected ${expectedStatus}, got ${res.status}`;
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
        reject(new Error(`${label} did not become ready within 120s`));
      }
    }, 120000);
  });
}

function killAll() {
  for (const { label, child } of children.reverse()) {
    try {
      console.log(`Stopping ${label} (pid ${child.pid})...`);
      child.kill('SIGTERM');
    } catch {}
  }
}

// --- Docker compose for Postgres + Redis ---
async function startInfra() {
  const composeFile = path.join(root, 'docker-compose.drg921.yml');
  const compose = `
services:
  postgres:
    image: postgres:16-alpine
    container_name: drg921-postgres
    environment:
      POSTGRES_USER: drg921
      POSTGRES_PASSWORD: drg921local
      POSTGRES_DB: opencrm_drg921
    ports:
      - "127.0.0.1:25432:5432"
    volumes:
      - drg921_pgdata:/var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U drg921"]
      interval: 5s
      timeout: 3s
      retries: 10
    networks: [drg921]

  redis:
    image: redis:8-alpine
    container_name: drg921-redis
    ports:
      - "127.0.0.1:26379:6379"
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
    name: drg921-network
`.trim();
  await writeFile(composeFile, compose + '\n');
  console.log('Starting Postgres and Redis containers...');
  execSync(`docker compose -f docker-compose.drg921.yml -p drg921 up -d --wait`, { cwd: root, stdio: 'inherit' });
  console.log('Postgres and Redis ready.');
}

// --- Seed data ---
async function seedData() {
  const accountId = randomBytes(16).toString('hex').replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, '$1-$2-$3-$4-$5');
  const activeAssetId = randomBytes(16).toString('hex').replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, '$1-$2-$3-$4-$5');
  const terminatedAssetId = randomBytes(16).toString('hex').replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, '$1-$2-$3-$4-$5');
  const subUuid = randomBytes(16).toString('hex').replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, '$1-$2-$3-$4-$5');
  const today = new Date();
  const asOf = today.toISOString().slice(0, 10);
  const effectiveStart = '2025-01-01';
  const effectiveEnd = '2027-12-31';
  const periodStart = '2025-01-01';
  const terminatedOn = '2026-06-15';

  fixture = {
    accountId, activeAssetId, terminatedAssetId, subUuid,
    asOf, effectiveStart, effectiveEnd, periodStart, terminatedOn,
    terminatedQuantity: 5,
  };

  const sql = `
SET search_path TO contract;

INSERT INTO subscriptions (uuid, subscription_number, customer_id, quote_id, status, plan_name,
  start_date, end_date, renewal_date, mrr, arr, currency_code, tenant_id, created_at, version)
VALUES ('${subUuid}', 'DRG921-SUB-001', '${accountId}', 'DRG921-Q-001', 'ACTIVE', 'DRG-921 Test Plan',
  '${effectiveStart}', '${effectiveEnd}', '${effectiveEnd}', 100.00, 1200.00, 'USD',
  '${tenantA}', NOW(), 0);

INSERT INTO assets (uuid, account_id, contract_line_id, subscription_id, product_ref, quantity,
  status, effective_start, effective_end, created_at, version)
VALUES ('${activeAssetId}', '${accountId}', 'DRG921-CL-001',
  (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921-PRODUCT-A', 10, 'ACTIVE', '${effectiveStart}', '${effectiveEnd}', NOW(), 0);

INSERT INTO assets (uuid, account_id, contract_line_id, subscription_id, product_ref, quantity,
  status, effective_start, effective_end, created_at, version)
VALUES ('${terminatedAssetId}', '${accountId}', 'DRG921-CL-002',
  (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921-PRODUCT-B', ${fixture.terminatedQuantity}, 'TERMINATED', '${effectiveStart}', '${terminatedOn}', NOW(), 0);

INSERT INTO asset_history (event_id, asset_id, account_id, event_type, effective_date, effective_end,
  contract_line_id, subscription_id, product_ref, quantity, applied_order)
VALUES ('${randomBytes(16).toString('hex').replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, '$1-$2-$3-$4-$5')}',
  '${activeAssetId}', '${accountId}', 'CREATED', '${effectiveStart}', '${effectiveEnd}',
  'DRG921-CL-001', (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921-PRODUCT-A', 10, 1);

INSERT INTO asset_history (event_id, asset_id, account_id, event_type, effective_date, effective_end,
  contract_line_id, subscription_id, product_ref, quantity, applied_order)
VALUES ('${randomBytes(16).toString('hex').replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, '$1-$2-$3-$4-$5')}',
  '${terminatedAssetId}', '${accountId}', 'CREATED', '${effectiveStart}', '${effectiveEnd}',
  'DRG921-CL-002', (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921-PRODUCT-B', ${fixture.terminatedQuantity}, 1);

INSERT INTO asset_history (event_id, asset_id, account_id, event_type, effective_date, effective_end,
  contract_line_id, subscription_id, product_ref, quantity, applied_order)
VALUES ('${randomBytes(16).toString('hex').replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, '$1-$2-$3-$4-$5')}',
  '${terminatedAssetId}', '${accountId}', 'TERMINATED', '${terminatedOn}', '${terminatedOn}',
  'DRG921-CL-002', (SELECT id FROM subscriptions WHERE uuid = '${subUuid}'),
  'DRG921-PRODUCT-B', ${fixture.terminatedQuantity}, 2);
`;

  console.log('Seeding fixture data...');
  const seedFile = path.join(artifacts, 'seed.sql');
  await writeFile(seedFile, sql);
  execSync(`cat "${seedFile}" | docker exec -i drg921-postgres psql -U drg921 -d opencrm_drg921`, {
    stdio: 'inherit', shell: true,
  });

  // Retrieve numeric assets.id for E2 (AssetController takes Long id, not UUID)
  const activeNumericId = execSync(
    `docker exec drg921-postgres psql -U drg921 -d opencrm_drg921 -t -A -c "SELECT id FROM contract.assets WHERE uuid = '${activeAssetId}'"`,
    { encoding: 'utf8' },
  ).trim();
  assert.ok(/^\d+$/.test(activeNumericId), `Active asset numeric id must be a number, got: ${activeNumericId}`);
  fixture.activeNumericId = activeNumericId;

  await writeFile(path.join(artifacts, 'fixture.json'), JSON.stringify(fixture, null, 2) + '\n');
  evidence.fixture = fixture;
  console.log(`Fixture seeded. Active asset numeric ID: ${activeNumericId}`);
}

// --- Main ---
async function main() {
  console.log(`\n=== DRG-921 AC-7 Acceptance Run ===`);
  console.log(`Source HEAD: ${sourceHead}`);
  console.log(`Timestamp: ${evidence.startedUtc}\n`);

  // C2: preflight port check including dead sentinels
  const portCheck = execSync("ss -tlnp | grep -E '19999|29092|28999|25432|26379|28080|28087|24200' || true", { encoding: 'utf8' }).trim();
  if (portCheck) {
    console.error(`ABORT: ports already bound:\n${portCheck}`);
    process.exit(1);
  }
  console.log('Preflight: all 8 ports clear (6 live + 2 dead sentinels).');

  // Create artifacts directory early (needed for seed.sql, fixture.json, evidence)
  await mkdir(artifacts, { recursive: true });

  // Start synthetic JWT issuer
  await new Promise((resolve) => issuerServer.listen(28999, '127.0.0.1', resolve));
  console.log('Synthetic JWT issuer listening on 127.0.0.1:28999');

  // Start infra (Postgres + Redis)
  await startInfra();

  // Verify Java in sanitized env
  const javaVer = execSync('java -version 2>&1 | head -1', { env: buildChildEnv(), encoding: 'utf8' }).trim();
  console.log(`Java in sanitized env: ${javaVer}`);
  assert.ok(/openjdk|java/i.test(javaVer), 'Java must be available in sanitized child env');

  // Build jars
  console.log('\nBuilding CAM jar...');
  execSync('./mvnw -pl services/contract-asset-management -am -DskipTests package -q', {
    cwd: path.join(root, 'backend'), env: buildChildEnv(), stdio: 'inherit', timeout: 300000,
  });
  const camJarSha = execSync('sha256sum services/contract-asset-management/target/*.jar', {
    cwd: path.join(root, 'backend'), encoding: 'utf8',
  }).trim().split(/\s+/)[0];
  evidence.jarSha256 = camJarSha;
  console.log(`CAM jar SHA: ${camJarSha}`);

  console.log('\nBuilding gateway jar...');
  execSync('./mvnw -pl services/gateway-service -am -DskipTests package -q', {
    cwd: path.join(root, 'backend'), env: buildChildEnv(), stdio: 'inherit', timeout: 300000,
  });
  const gwJarSha = execSync('sha256sum services/gateway-service/target/*.jar', {
    cwd: path.join(root, 'backend'), encoding: 'utf8',
  }).trim().split(/\s+/)[0];
  evidence.gatewaySha256 = gwJarSha;
  console.log(`Gateway jar SHA: ${gwJarSha}`);

  // Launch CAM
  const camJar = execSync('ls services/contract-asset-management/target/*.jar', {
    cwd: path.join(root, 'backend'), encoding: 'utf8',
  }).trim();
  const { logLines: camLog } = await launchProcess('CAM', 'java', [
    '-jar', camJar,
    '--server.port=28087',
    '--server.address=127.0.0.1',
    '--spring.profiles.active=test',
    '--spring.datasource.url=jdbc:postgresql://127.0.0.1:25432/opencrm_drg921?currentSchema=contract',
    '--spring.datasource.username=drg921',
    '--spring.datasource.password=drg921local',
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

  // B2 guard: check CAM log for group-join
  const kafkaJoin = camLog.some(l => /group.?join|consumer.*contract-asset-management/i.test(l));
  if (kafkaJoin) {
    console.error('ABORT: CAM log shows Kafka group join — shared broker leak!');
    killAll();
    process.exit(1);
  }
  evidence.camKafkaGuard = 'PASS: no group-join detected in startup log';

  // Check CAM profile
  const camProfile = camLog.find(l => /active profile|falling back.*default|profiles.*active/i.test(l))
    || 'log line not captured (startup log buffered by JVM)';
  evidence.camActiveProfile = camProfile;
  evidence.camLaunchProfile = 'test (--spring.profiles.active=test, explicit on command line)';
  console.log(`CAM started. Profile: ${camProfile}. No Kafka group join.`);

  // Seed fixture data
  await seedData();

  // Launch Gateway
  const gwJar = execSync('ls services/gateway-service/target/*.jar', {
    cwd: path.join(root, 'backend'), encoding: 'utf8',
  }).trim();
  // C1: no --spring.profiles.active — default profile
  const { logLines: gwLog } = await launchProcess('Gateway', 'java', [
    '-jar', gwJar,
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

  // C1 guard: abort on dev profile
  const devProfile = gwLog.some(l =>
    /opencrm\.security\.mode=dev/i.test(l) || /permits every request without authentication/i.test(l));
  if (devProfile) {
    console.error('ABORT: Gateway running in dev mode — security disabled!');
    killAll();
    process.exit(1);
  }
  evidence.gatewayDevGuard = 'PASS: no dev-mode log detected';
  const gwProfile = gwLog.find(l => /active profile|falling back.*default|profiles.*active/i.test(l))
    || 'log line not captured (startup log buffered by JVM)';
  evidence.gatewayActiveProfile = gwProfile;
  evidence.gatewayLaunchProfile = 'default (no --spring.profiles.active flag on command line, SPRING_PROFILES_ACTIVE stripped from env)';

  // C2: verify sentinel ports (19999, 29092) still not bound
  const sentinelCheck = execSync("ss -tlnp | grep -E '19999|29092' || true", { encoding: 'utf8' }).trim();
  if (sentinelCheck) {
    console.error(`ABORT: sentinel ports are bound:\n${sentinelCheck}`);
    killAll();
    process.exit(1);
  }
  evidence.sentinelPortCheck = 'PASS: 19999 and 29092 unbound during run';
  console.log(`Gateway started in JWT mode (C1 verified). Profile: ${gwProfile}. Sentinels clear.`);

  // --- Run 42-case API matrix ---
  console.log('\n--- API Matrix (42 cases) ---\n');
  const eps = endpoints();
  for (const callerName of Object.keys(callers)) {
    console.log(`\nCaller: ${callerName}`);
    const exp = expected[callerName];
    for (let i = 0; i < eps.length; i++) {
      await runCase(eps[i], callerName, exp[i]);
    }
  }

  // --- Summary ---
  evidence.fixtureJwksReads = fixtureJwksReads;
  evidence.completedUtc = new Date().toISOString();
  console.log(`\n--- Results ---`);
  console.log(`Total: ${evidence.totalCases}, Passed: ${evidence.passed}, Failed: ${evidence.failed}, Blocked: ${evidence.blocked}`);

  // Count verification
  const counts = { 200: 0, 401: 0, 403: 0, 404: 0 };
  for (const e of evidence.entries) {
    if (e.status === 'PASS' && e.expected in counts) counts[e.expected]++;
  }
  console.log(`\nExpected counts: 200=${counts[200]} (want 15), 403=${counts[403]} (want 14), 401=${counts[401]} (want 7), 404=${counts[404]} (want 6)`);

  // Write evidence with per-attempt filename
  const attemptTs = evidence.startedUtc.replace(/[:.]/g, '-').slice(0, 19);
  const evidenceFile = `evidence-${sourceHead.slice(0, 8)}-${attemptTs}.json`;
  evidence.evidenceFile = evidenceFile;
  await writeFile(path.join(artifacts, evidenceFile), JSON.stringify(evidence, null, 2) + '\n');
  console.log(`\nEvidence written to .acceptance-artifacts/drg921/${evidenceFile}`);
}

// --- Teardown ---
async function teardown() {
  console.log('\n--- Teardown ---');
  killAll();
  issuerServer.close();
  try {
    execSync('docker compose -f docker-compose.drg921.yml -p drg921 down -v', { cwd: root, stdio: 'inherit' });
  } catch {}
  // C2: verify all 8 ports free
  const postCheck = execSync("ss -tlnp | grep -E '19999|29092|28999|25432|26379|28080|28087|24200' || true", { encoding: 'utf8' }).trim();
  evidence.teardown = {
    portsCleared: !postCheck,
    remainingPorts: postCheck || 'none',
    teardownUtc: new Date().toISOString(),
  };
  if (postCheck) {
    console.warn(`WARNING: ports still bound after teardown:\n${postCheck}`);
  } else {
    console.log('All 8 ports verified free (6 live + 2 dead sentinels).');
  }
  // Rewrite evidence with teardown info
  try {
    const f = evidence.evidenceFile || `evidence-${sourceHead.slice(0, 8)}.json`;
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
          evidence.entries.push({ id: entryId, endpoint: `GET ${ep.path}`, caller: callerName, expected: null, actual: null, status: 'BLOCKED', detail: err.message });
          evidence.blocked++;
        }
      }
    }
  }
} finally {
  await teardown();
}

if (evidence.failed > 0 || evidence.blocked > 0) process.exitCode = 1;
