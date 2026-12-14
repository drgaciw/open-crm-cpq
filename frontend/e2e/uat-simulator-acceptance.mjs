/**
 * Deterministic single-simulator acceptance against synthetic fixtures.
 *
 * Refuses to launch unless `--mock` is set. The runner then rejects :4200, :8080
 * and :8081, intercepts every /api call, and aborts anything other than
 * POST /api/v1/pricing/simulate and safe reads. It never forwards a request.
 *
 *   node e2e/uat-simulator-acceptance.mjs --mock --base http://127.0.0.1:14171
 *
 * Point `--base` at an isolated static CRM listener, not the dev server or the API.
 * Offline checks (no browser): node --test e2e/uat/specs/simulator-acceptance.test.mjs
 */
import { parseArgs } from 'node:util';

const { values } = parseArgs({
  options: {
    mock: { type: 'boolean', default: false },
    base: { type: 'string' },
  },
  strict: true,
});

if (values.mock !== true) {
  console.error(
    'Refusing to start without --mock. This acceptance script never calls a live pricing service.',
  );
  process.exit(2);
}

const { chromium } = await import('playwright');
const { runSimulatorAcceptance } = await import('./uat/specs/simulator-acceptance.mjs');

const browser = await chromium.launch({ headless: true });
const page = await browser.newPage();
let failed = 0;
try {
  const results = await runSimulatorAcceptance(page, { mock: true, base: values.base });
  for (const result of results) {
    if (!result.ok) failed += 1;
    console.log(`${result.ok ? 'PASS' : 'FAIL'} ${result.id} - ${result.detail}`);
  }
} catch (error) {
  failed += 1;
  console.error(error instanceof Error ? error.message : error);
} finally {
  await browser.close();
}
process.exit(failed ? 1 : 0);
