/**
 * Run after packaging pricing, quote and pricebook and building the Angular CRM app.
 * Requires Docker and Playwright Chromium. Uses only throwaway Docker resources on an
 * internal network with no published ports. No existing tenant or credentials are used.
 */
import assert from 'node:assert/strict';
import { generateKeyPairSync, randomUUID, sign } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { setTimeout as wait } from 'node:timers/promises';
import { startMockServer } from './visual/mock-api.mjs';
import { launch } from './lib/browser.mjs';

const root = fileURLToPath(new URL('../../', import.meta.url));
const output = resolve(process.env.PILOT_EVIDENCE || 'test-results/managed-pricing');
mkdirSync(output, { recursive: true });
const network = 'prm-' + randomUUID().slice(0, 12);
const tenant = randomUUID();
const issuer = 'http://issuer:8000/' + tenant;
const java = 'maven:3.9-eclipse-temurin-25';
const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const identities = new Map();
function token(role) {
  if (!identities.has(role)) identities.set(role, randomUUID());
  const oid = identities.get(role);
  const enc = data => Buffer.from(JSON.stringify(data)).toString('base64url');
  const now = Math.floor(Date.now() / 1000);
  const claims = { iss: issuer, aud: 'pilot', sub: oid, oid, tid: tenant, iat: now,
    exp: now + 600, scp: 'access_as_user', roles: [role, 'CPQ.User'] };
  const input = enc({ alg: 'RS256', kid: 'pilot' }) + '.' + enc(claims);
  return input + '.' + sign('sha256', Buffer.from(input), privateKey).toString('base64url');
}

const containers = [];
function docker(args, input = '') {
  const result = execFileSync('docker', args, { encoding: 'utf8', input, timeout: 90000,
    maxBuffer: 8 * 1024 * 1024, stdio: ['pipe', 'pipe', 'pipe'] });
  return result.trim();
}
function run(name, memory, ...args) {
  const id = docker(['run', '-d', '--network', network, '--network-alias', name, '--name', network + '-' + name,
    '--cpus', '2', '--memory', memory, ...args]);
  containers.push({ name, id });
}
const hosts = { disabled: 'disabled:8082', books: 'books:8089', pricing: 'pricing:8082', quote: 'quote:8084' };
function start(name, module, ...options) {
  const jar = resolve(root, 'backend/services/' + module + '-service/target/' + module + '-service-1.0.0-SNAPSHOT.jar');
  const security = name === 'books' ? [] : ['--opencrm.security.mode=jwt',
    '--opencrm.security.jwt.issuer-uri=' + issuer, '--opencrm.security.jwt.jwk-set-uri=http://issuer:8000/keys.json',
    '--opencrm.security.jwt.audiences=pilot'];
  run(name, '700m', '--mount', 'type=bind,source=' + jar + ',target=/service.jar,readonly',
    '-e', 'DB_HOST=db', '-e', 'DB_PASSWORD=postgres', '-e', 'DB_NAME=pilot', '-e', 'SPRING_DATA_REDIS_HOST=cache',
    '-e', 'PRICEBOOK_SERVICE_URL=http://books:8089', '-e', 'PRICING_SERVICE_URL=http://pricing:8082',
    java, 'java', '-Xmx312m', '-XX:ActiveProcessorCount=2', '-XX:+UseSerialGC', '-jar', '/service.jar',
    '--spring.profiles.active=dev', '--spring.kafka.listener.auto-startup=false', '--opencrm.outbox.relay.enabled=false',
    '--logging.level.com.opencrm=INFO', ...security, ...options);
}

function call(name, path, body, role = 'DealDesk') {
  // Send bearer material via stdin. Never expose it in the process list or the test report.
  const result = docker(['exec', '-i', network + '-issuer', 'curl', '-sS', '--max-time', '45',
    '--write-out', '\\n%{http_code}', '--config', '-', 'http://' + hosts[name] + path],
    'header = "Authorization: Bearer ' + token(role) + '"\nheader = "Content-Type: application/json"\n' +
      (body === undefined ? '' : 'data = ' + JSON.stringify(JSON.stringify(body)) + '\n'));
  const status = Number(result.slice(-3));
  return { status, body: result.slice(0, -3).trim() };
}
function api(name, path, body, role) {
  const result = call(name, '/api/v1/' + path, body, role);
  assert.ok(result.status >= 200 && result.status < 300, path + ' ' + result.status + ' ' + result.body);
  const envelope = JSON.parse(result.body);
  assert.equal(envelope.success, true, result.body);
  return envelope.data;
}

async function ready(name) {
  for (let i = 0; i < 90; i++) {
    try {
      const { status } = call(name, '/actuator/health/liveness');
      if ([200, 401, 403, 404].includes(status)) return;
    } catch { /* Spring is still starting */ }
    if (docker(['inspect', '-f', '{{.State.Running}}', network + '-' + name]) !== 'true') break;
    await wait(1000);
  }
  throw Error(name + ' failed startup');
}

async function setup() {
  run('issuer', '160m', java, 'sh', '-c', 'mkdir /keys && exec jwebserver -b 0.0.0.0 -p 8000 -d /keys');
  const jwk = { ...publicKey.export({ format: 'jwk' }), kid: 'pilot', alg: 'RS256', use: 'sig' };
  docker(['exec', '-i', network + '-issuer', 'sh', '-c', 'cat > /keys/keys.json'], JSON.stringify({ keys: [jwk] }));
  run('db', '384m', '-e', 'POSTGRES_DB=pilot', '-e', 'POSTGRES_PASSWORD=postgres', 'postgres:16-alpine');
  run('cache', '128m', 'redis:7-alpine');
  docker(['exec', network + '-db', 'sh', '-c', 'until pg_isready -h localhost -U postgres; do sleep 1; done']);
  start('quote', 'quote');
  start('pricing', 'pricing', '--opencrm.pricing.line-rules.enabled=true', '--opencrm.pricing.managed.tenants=' + tenant);
  // Pricing owns the shared schema. Pricebook validates it at startup.
  for (let attempt = 0; attempt < 60; attempt++) {
    const migrated = docker(['exec', network + '-db', 'psql', '-U', 'postgres', '-d', 'pilot',
      '-Atc', "SELECT to_regclass('pricing.managed_policy_comparisons') IS NOT NULL"]);
    if (migrated === 't') break;
    await wait(1000);
  }
  start('books', 'pricebook');
  await ready('pricing');
  await ready('quote');
  await ready('books');
  start('disabled', 'pricing');
  // Populate the pricing-side catalog replica without contacting an external event bus.
  docker(['exec', network + '-db', 'psql', '-U', 'postgres', '-d', 'pilot', '-v', 'ON_ERROR_STOP=1',
    '-c', "INSERT INTO pricing.pricing_products (uuid, external_id, name, product_type, list_price, currency) " +
      "VALUES (gen_random_uuid(), 'SEAT-100', 'Pilot named seat', 'SAAS_SEAT_NAMED', 100, 'USD')"]);
  const book = api('books', 'price-books', { name: 'Pilot Seat USD', region: 'EMEA', currency: 'USD', isDefault: false });
  const path = 'price-books/' + book.id;
  api('books', path + '/entries', { productExternalId: 'SEAT-100', listPrice: 100, currency: 'USD' });
  assert.equal(api('books', path + '/publish', {}).status, 'PUBLISHED');
  api('pricing', 'pricing-customers', { name: 'Pilot EMEA', externalId: 'PILOT-EMEA', segment: 'SMB',
    region: 'EMEA', type: 'DIRECT' }, 'Admin');
  assert.deepEqual(api('pricing', 'rule-sets/managed'), []);
  for (let index = 1; index <= 10; index++) {
    api('pricing', 'rule-sets', { name: 'Pilot draft ' + index }, 'Admin');
  }
  const sets = api('pricing', 'rule-sets?size=20');
  const rules = api('pricing', 'rules/library?size=20');
  evidence('inventory', { sets, rules });
  assert.equal(sets.content.length, 11);
  assert.equal(sets.content.filter(s => s.status === 'DRAFT' && s.rulesInSet === 0).length, 10);
  assert.equal(rules.content.filter(r => r.summaryReviewed).length, 11);
  assert.equal(api('pricing', 'rules/library?status=ACTIVE&ruleType=PRICING').totalElements, 8);
  assert.ok(api('pricing', 'rules/library?q=12%25').content.some(r => r.name === 'Named Seat Volume Discount'));
  console.log('Pilot fixtures ready');
}

function evidence(file, data) {
  writeFileSync(resolve(output, file + '.json'), JSON.stringify(data, null, 2));
}

function quote(version, expected) {
  const draft = api('quote', 'quotes', { name: 'Pilot v' + version, customerExternalId: 'PILOT-EMEA',
    dealExternalId: randomUUID(), currency: 'USD', region: 'EMEA', durationInMonths: 12,
    startDate: new Date().toISOString().slice(0, 10) }, 'CPQ.User');
  const route = 'quotes/' + draft.id;
  api('quote', route + '/line-items', { productExternalId: 'SEAT-100', productName: 'Pilot named seat',
    productType: 'SAAS_SEAT_NAMED', listPrice: 100, quantity: 500, sortOrder: 0 }, 'CPQ.User');
  api('quote', route + '/calculate', {}, 'CPQ.User');
  const saved = api('quote', route, undefined, 'CPQ.User');
  const [line] = api('quote', route + '/line-items', undefined, 'CPQ.User');
  evidence('quote-' + version, { saved, line });
  assert.equal(saved.totalAmount, expected);
  assert.equal(line.unitPrice, expected / 500);
  assert.equal(line.extendedAmount, expected);
  assert.equal(String(saved.lineItems[0].pricingRevision), String(version));
  assert.equal(line.pricingRevision, saved.lineItems[0].pricingRevision);
  assert.equal(line.pricingReason, saved.lineItems[0].pricingReason);
  if (version === 2) {
    const waterfall = api('pricing', 'pricing/waterfall/' + saved.quoteNumber);
    evidence('waterfall', waterfall);
    assert.equal(saved.totalDiscount, 6000);
    assert.equal(line.pricingExplanationCode, 'DISC_VOLUME_NAMED_SEAT');
    const discounts = waterfall.steps.filter(step => step.stepType === 'DISCOUNT');
    assert.equal(discounts.length, 1);
    assert.equal(discounts[0].amount, -6000);
    assert.equal(String(discounts[0].revision), '2');
    assert.equal(discounts[0].reason, 'DISC_VOLUME_NAMED_SEAT');
    assert.equal(waterfall.netPrice, 44000);
  }
  console.log('Quote', saved.quoteNumber, 'revision', version, 'total', saved.totalAmount);
  return saved;
}

async function exercise(page, url) {
  // The SPA shell substitutes for the gateway. The services verify each signed test identity.
  await page.context().addCookies([{ name: 'XSRF-TOKEN', value: randomUUID(), url }]);
  let actor = 'DealDesk';
  const managed = '/api/v1/rule-sets/managed';
  await page.route(url => /^\/api\/v1\/(rules|rule-sets)(\/|$)/.test(url.pathname), async route => {
    const request = route.request();
    const target = new URL(request.url());
    const response = call('pricing', target.pathname + target.search, request.postDataJSON() ?? undefined, actor);
    if (response.status >= 400) console.error(actor, request.url(), response.body);
    await route.fulfill({ ...response, contentType: 'application/json' });
  });
  const editor = page.getByTestId('managed-policies');
  const button = id => editor.getByTestId(id);
  async function open(role, select) {
    actor = role;
    console.log('Opening editor', role, select || 'new');
    await page.goto(url + '/rule-sets');
    await page.getByRole('tab', { name: 'Managed policies' }).click();
    await editor.waitFor();
    if (select) await button('history-list').getByRole('button', { name: new RegExp('v' + select + ' ') }).click();
  }
  async function post(id, suffix) {
    console.log(actor, id);
    const [response] = await Promise.all([
      page.waitForResponse(r => new URL(r.url()).pathname === managed + suffix && r.request().method() === 'POST'),
      button(id).click(),
    ]);
    const result = await response.json();
    assert.ok(response.ok() && result.success, JSON.stringify(result));
    return result.data;
  }
  async function compare(draft) {
    await button('context-customer-0').fill('PILOT-EMEA');
    await editor.getByLabel('Context region', { exact: true }).fill('EMEA');
    await button('context-product-0-0').fill('SEAT-100');
    await button('context-quantity-0-0').fill('500');
    const response = await post('compare-button', '/' + draft.id + '/compare');
    const [row] = response.results;
    assert.ok(!row.error, row.error);
    await button('compare-row').waitFor();
    return row;
  }
  async function release(version, expected) {
    await open('DealDesk', version === 3 ? 1 : null);
    if (version !== 3) {
      await editor.getByRole('button', { name: 'Use named seat template' }).click();
      await editor.getByLabel('Region', { exact: true }).fill('EMEA');
      if (version === 1) {
        const values = editor.getByLabel('Value', { exact: true });
        assert.equal(await values.count(), 3);
        for (const input of await values.all()) await input.fill('0');
      }
    }
    const draft = await post(version === 3 ? 'rollback-button' : 'save-draft', '');
    assert.equal(draft.version, version);
    const path = '/' + draft.id;
    assert.equal(call('pricing', managed + path + '/submit', { digest: draft.digest }).status, 409);
    const row = await compare(draft);
    evidence('comparison-' + version, row);
    assert.equal(row.candidate.waterfall.netPrice, expected);
    if (version === 2) {
      assert.equal(row.baseline.waterfall.netPrice, 50000);
      assert.equal(row.delta, -6000);
      const visible = await button('compare-results').innerText();
      assert.match(visible, /50,000.00/);
      assert.match(visible, /44,000.00/);
      await button('compare-results').screenshot({ path: resolve(output, 'comparison.png') });
    }
    if (version === 3) assert.equal(row.delta, 6000);
    const submitted = await post('submit-button', path + '/submit');
    assert.equal(submitted.status, 'SUBMITTED');
    await open('CFO', version);
    const reviewed = await post('approve-button', path + '/approve');
    assert.equal(reviewed.status, 'APPROVED');
    await open('Admin', version);
    await compare(draft);
    const published = await post('publish-button', path + '/publish');
    assert.equal(published.digest, draft.digest);
    assert.equal(published.status, 'PUBLISHED');
    return quote(version, expected);
  }
  await release(1, 50000);
  const discounted = await release(2, 44000);
  await release(3, 50000);
  const history = api('pricing', 'rule-sets/managed');
  evidence('history', history);
  assert.deepEqual(history.map(row => row.status), ['PUBLISHED', 'SUPERSEDED', 'SUPERSEDED']);
  assert.equal(history[0].digest, history[2].digest);
  assert.equal(api('quote', 'quotes/' + discounted.id, undefined, 'CPQ.User').totalAmount, 44000);
  assert.equal(call('pricing', managed, undefined, 'CPQ.User').status, 403);
  console.log('Rollback verified. Historical quote retained.');

  // A second instance with untouched production defaults must ignore the allowlisted
  // instance's release, even when it reads the same tenant, customer and catalog.
  await ready('disabled');
  const control = api('disabled', 'pricing/simulate', {
    customerExternalId: 'PILOT-EMEA', quoteExternalId: 'PILOT-CONTROL', currency: 'USD',
    region: 'EMEA', durationInMonths: 12, subscriptionType: 'NEW',
    lineItems: [{ productExternalId: 'SEAT-100', lineItemType: 'SAAS_SEAT_NAMED', quantity: 500 }],
  });
  assert.equal(control.waterfall.netPrice, 50000);
  assert.equal(control.lineResults[0].metadata?.policyVersion, undefined);
  const library = api('disabled', 'rules/library?q=500&readiness=NOT_READY&ruleType=PRICING&status=ACTIVE');
  evidence('disabled', { control, library });
  const seat = library.content.find(r => r.name === 'Named Seat Volume Discount');
  assert.match(seat.readinessReason, /line pricing is off/i);
  await page.route(target => target.pathname === '/api/v1/rules/library', async route => {
    assert.equal(route.request().method(), 'GET');
    const target = new URL(route.request().url());
    await route.fulfill({ ...call('disabled', target.pathname + target.search), contentType: 'application/json' });
  });
  await page.goto(url + '/rule-sets');
  await page.getByRole('tab', { name: 'All pricing rules' }).click();
  await Promise.all([
    page.waitForResponse(r => new URL(r.url()).searchParams.get('q') === '500'),
    page.getByLabel('Search pricing rules').fill('500'),
  ]);
  await page.getByText(seat.name, { exact: true }).click();
  const dialog = page.getByRole('dialog');
  const detail = await dialog.innerText();
  assert.ok(detail.includes(seat.readinessReason) && detail.includes('12%'));
  assert.equal(await dialog.locator('input, textarea').count(), 0);
  await dialog.screenshot({ path: resolve(output, 'read-only.png') });
  console.log('Default configuration verified. Line pricing off, no policy version and $50,000 net.');
}

let server, browser, page;
docker(['network', 'create', '--internal', network]);
try {
  await setup();
  server = await startMockServer({ port: 0 });
  ({ browser, page } = await launch({ timeoutMs: 20000 }));
  await exercise(page, server.url);
} catch (error) {
  if (page) writeFileSync(resolve(output, 'failed-page.txt'), await page.locator('body').innerText());
  for (const { name, id } of containers) {
    if (!hosts[name]) continue;
    writeFileSync(resolve(output, name + '.log'), docker(['logs', '--tail', '175', id]));
  }
  throw error;
} finally {
  await browser?.close();
  await server?.close();
  for (const { id } of containers.reverse()) docker(['rm', '-fv', id]);
  docker(['network', 'rm', network]);
}
