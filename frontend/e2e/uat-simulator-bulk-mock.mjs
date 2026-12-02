/**
 * Browser run of the pricing simulator Bulk cases against the local Angular dev server, with every /api
 * request mocked in the browser. Never touches a backend. Start the app first (nx serve crm), then:
 *   npm run e2e:simulator:mock
 */
import { launch, BASE } from './lib/browser.mjs';
import { runBulkSuite } from './uat/specs/simulator.mjs';

const { browser, page } = await launch();
let failed = 0;
try {
  for (const r of await runBulkSuite(page, { base: BASE, mock: true })) {
    if (!r.ok) failed += 1;
    console.log(`${r.ok ? 'PASS' : 'FAIL'} ${r.id} - ${r.detail}`);
  }
} finally {
  await browser.close();
}
console.log(failed ? `${failed} bulk case(s) failed` : 'all bulk cases passed');
process.exit(failed ? 1 : 0);
