/**
 * Synthetic-only UI resilience run. Install axe-core@4.13.0 separately and set AXE_PATH
 * to its axe.min.js. node e2e/uat-wizard-resilience.mjs --dir <evidence> [--clef]
 * --clef sends only the cropped, mocked wizard progress areas to Workers AI.
 */
import assert from 'node:assert/strict';
import { mkdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { parseArgs } from 'node:util';
import { BASE, launch } from './lib/browser.mjs';
import { installWizardMocks } from './uat-cpq-wizard.mjs';
import { clefRequest, clefScores, cloudflare, wizardUrl } from './uat-clef-mcp.mjs';

const {
  values: { dir, clef },
} = parseArgs({
  options: {
    dir: { type: 'string', default: '.ci-tmp/wizard-resilience' },
    clef: { type: 'boolean', default: false },
  },
});
assert.ok(process.env.AXE_PATH, 'Set AXE_PATH to axe.min.js');
const crm = wizardUrl(BASE, 'crm');
const cpq = wizardUrl(BASE, 'cpq');
await mkdir(dir, { recursive: true });
const report = { checks: [], scans: [], screenshots: [], errors: [] };
const images = new Map();
const { browser, page } = await launch({
  timeoutMs: 15000,
  contextOptions: { serviceWorkers: 'block', reducedMotion: 'reduce' },
});
const test = (id) => page.getByTestId(id);
const progress = page.locator('app-wizard-progress');
const confirm = (label) => {
  report.checks.push(label);
  console.log('PASS', label);
};
page.on('pageerror', (error) => report.errors.push(error.name));

async function audit(name, capture = true) {
  await page.evaluate(() => document.fonts.ready);
  if (!(await page.evaluate(() => !!window.axe))) await page.addScriptTag({ path: process.env.AXE_PATH });
  const scan = await page.evaluate(async () => {
    const { violations, incomplete, passes } = await window.axe.run(document, {
      runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'] },
    });
    return {
      version: window.axe.version,
      passes: passes.length,
      incomplete: incomplete.map((v) => v.id),
      violations: violations.map((v) => ({ id: v.id, impact: v.impact, targets: v.nodes.map((n) => n.target) })),
    };
  });
  report.scans.push({ name, ...scan });
  if (!capture) return;
  assert.ok(
    await progress.evaluate(
      (el) => el.getBoundingClientRect().right <= innerWidth && el.scrollWidth <= el.clientWidth + 1,
    ),
  );
  // Confine every screenshot to the header, step summary and stage navigation.
  const header = page.viewportSize().height < 300 ? progress : page.locator('app-page-header');
  await header.evaluate((el) => el.scrollIntoView({ block: 'start', behavior: 'instant' }));
  const top = await header.boundingBox();
  const nav = await page
    .locator('[data-testid="crm-wizard-path"], [data-testid="wizard-progress-nav"]')
    .boundingBox();
  const clip = { x: top.x, y: top.y, width: top.width, height: nav.y + nav.height - top.y };
  const image = name + '.png';
  const bytes = await page.screenshot({ clip, animations: 'disabled', path: join(dir, image) });
  images.set(image, bytes);
  report.screenshots.push({ image });
}

async function exercise() {
  const mocks = await installWizardMocks(page, BASE);
  const suppressed =
    crm + '?organizationName=Demo&contactEmail=buyer@example.invalid&leadStatus=QUALIFIED&suppressed=true';
  await page.goto(suppressed);
  await test('crm-wizard-refusal').waitFor();
  assert.ok(await test('crm-wizard-advance').isDisabled());
  assert.equal(await progress.getAttribute('data-state'), 'blocked');
  await audit('crm-suppressed');
  await page.reload();
  await test('crm-wizard-refusal').waitFor();
  const checkbox = test('crm-wizard-suppressed').getByRole('checkbox');
  assert.ok(await checkbox.isChecked());
  await checkbox.press('Space');
  // Space can finish before Angular clears the native disabled state.
  const advance = page.locator('button[data-testid="crm-wizard-advance"]:enabled');
  await advance.waitFor({ state: 'visible' });
  await advance.press('Enter');
  await page.locator('[role=progressbar][aria-valuenow="100"]').waitFor();
  await audit('crm-completed');
  confirm('CRM blocked after reload, keyboard recovery and completion');
  await test('crm-wizard-reset').press('Enter');
  await page.locator('[role=progressbar][aria-valuenow="0"]').waitFor();
  confirm('CRM reset returns to step one');

  await page.goto(cpq);
  await test('wizard-s1-create-form').waitFor();
  const first = test('wizard-step-S1');
  await first.press('ArrowLeft');
  await page.locator('[data-testid="wizard-step-S6"]:focus').waitFor();
  await page.keyboard.press('Enter');
  assert.equal(await first.getAttribute('aria-current'), 'step');
  await page.keyboard.press('Home');
  assert.ok(await first.evaluate((el) => el === document.activeElement));
  confirm('CPQ roving keyboard focus wraps and cannot activate locked stages');
  await test('wizard-s1-name-input').fill('Demo Resilience');
  await test('wizard-s1-customer-input').fill('SYNTHETIC-UAT');
  const create = test('wizard-s1-create-btn');
  mocks.injectOnce(
    (method, path) => method === 'POST' && path === '/api/v1/quotes',
    () => ({ status: 503, body: { errorCode: 'QUOTE_SERVICE_UNAVAILABLE', message: 'Synthetic outage' } }),
  );
  await create.click();
  await test('wizard-stage-error-banner').waitFor();
  assert.equal(await test('wizard-s1-name-input').inputValue(), 'Demo Resilience');
  assert.ok(await create.isEnabled());
  await page.locator('mat-snack-bar-container').waitFor({ state: 'hidden' });
  await audit('cpq-create-outage', false);
  confirm('CPQ create 503 retains input and enables retry');
  await create.dblclick();
  await page.waitForURL(/\/quotes\/\d+\/wizard/);
  await test('wizard-configure-stage').waitFor();
  assert.equal(
    mocks.ledger.requests.filter((r) => r.method === 'POST' && r.pathname === '/api/v1/quotes').length,
    2,
  );
  assert.equal(mocks.quotes.size, 1);
  await page.reload();
  await test('wizard-configure-stage').waitFor();
  await audit('cpq-configure');
  confirm('CPQ double click creates one draft, reload restores configuration');

  const quote = mocks.seedPricedQuote({ id: 721 });
  mocks.injectOnce(
    (method, path) => method === 'GET' && path === '/api/v1/quotes/' + quote.id,
    () => ({ status: 503, body: { errorCode: 'QUOTE_SERVICE_UNAVAILABLE', message: 'Synthetic outage' } }),
  );
  await page.goto(BASE + '/quotes/' + quote.id + '/wizard');
  await test('wizard-unavailable').waitFor();
  await page.locator('mat-snack-bar-container').waitFor({ state: 'hidden' });
  await audit('cpq-unavailable', false);
  await test('wizard-retry').press('Enter');
  await test('wizard-pricing-stage').waitFor();
  confirm('CPQ load 503 recovers via keyboard retry');

  // Equivalent layout widths of a 1280px viewport at 100%, 200% and 400% zoom.
  for (const factor of [1, 2, 4]) {
    await page.setViewportSize({ width: 1280 / factor, height: 960 / factor });
    await audit('cpq-review-' + factor + 'x');
  }
  const region = page.getByRole('region', { name: /Line Pricing Breakdown/ });
  await region.focus();
  await page.keyboard.press('ArrowRight');
  await page.waitForFunction(() => document.querySelector('.table-scroll')?.scrollLeft > 0);
  confirm('CPQ line pricing scrolls with keyboard at 320 CSS pixels');
  const accepted = mocks.seedPricedQuote({ id: 722, status: 'ACCEPTED' });
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto(BASE + '/quotes/' + accepted.id + '/wizard');
  await test('wizard-handoff-stage').waitFor();
  await page.locator('[role=progressbar][aria-valuenow="100"]').waitFor();
  await audit('cpq-accepted');
  assert.deepEqual(mocks.ledger.approvalDirectWrites, []);
  assert.deepEqual(report.errors, []);
  confirm('CPQ accepted handoff, no direct approval writes or page exceptions');
}

try {
  await exercise();
  if (clef) {
    const accounts = process.env.CLOUDFLARE_ACCOUNT_ID
      ? [{ id: process.env.CLOUDFLARE_ACCOUNT_ID }]
      : await cloudflare('');
    assert.equal(accounts.length, 1);
    assert.match(accounts[0].id, /^[a-f0-9]{32}$/i);
    for (const shot of report.screenshots) {
      const data = images.get(shot.image).toString('base64');
      const body = clefRequest([{ type: 'image', mimeType: 'image/png', data }]);
      const result = await cloudflare('/' + accounts[0].id + '/ai/run/@cf/cloudflare/clef', body);
      shot.scores = clefScores(result.answers);
      shot.review = Object.values(shot.scores).some((score) => score < 0.8);
    }
  }
  assert.deepEqual(
    report.scans.flatMap((scan) => scan.violations),
    [],
  );
  confirm('No axe violations across ' + report.scans.length + ' full page scans');
} finally {
  await browser.close();
  await writeFile(join(dir, 'resilience.json'), JSON.stringify(report, null, 2));
}
