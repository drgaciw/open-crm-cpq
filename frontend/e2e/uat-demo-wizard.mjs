/** Read-only wizard resumes, one quote for every status/approval combination. */
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { parseArgs } from 'node:util';
import { launch } from './lib/browser.mjs';

async function verifyDemo() {
  const { values: { dir } } = parseArgs({ options: { dir: { type: 'string', default: '.ci-tmp/demo' } } });
  const { quotes } = JSON.parse(await readFile(resolve(dir, 'quotes.json'), 'utf8'));
  const samples = new Map();
  for (const quote of quotes.quotes) samples.set(quote.status + '/' + quote.approvalState, quote);
  assert.equal(samples.size, 8, 'Expected all demo quote and approval states');
  const { page, browser } = await launch({ timeoutMs: 10000 });
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  page.on('response', response => {
    if (new URL(response.url()).pathname.startsWith('/api/') && !response.ok()) errors.push(response.status());
  });
  try {
    for (const [label, quote] of samples) {
      assert.ok(Number.isSafeInteger(quote.id) && quote.name.startsWith('DEMO-Q-'));
      await page.goto('http://localhost:4200/quotes/' + quote.id + '/wizard');
      const progress = page.locator('app-wizard-progress [role=progressbar]');
      if (['ACCEPTED', 'CANCELLED', 'EXPIRED'].includes(quote.status)) {
        const banner = page.getByTestId('wizard-terminal-banner');
        assert.ok((await banner.innerText()).includes(quote.status));
        assert.equal(await banner.getByRole('link', { name: 'View Quote' }).getAttribute('href'), '/quotes/' + quote.id);
        if (quote.status !== 'ACCEPTED') {
          const closed = await page.locator('app-wizard-progress').innerText();
          assert.ok(closed.toLowerCase().includes(quote.status.toLowerCase()));
          assert.equal(await progress.count(), 0);
          assert.deepEqual(errors, []);
          console.log('PASS', label, 'quote', quote.id, 'closed');
          continue;
        }
      } else {
        assert.equal((await page.getByTestId('wizard-quote-id').innerText()).trim(), String(quote.id));
        assert.equal((await page.getByTestId('wizard-quote-status').innerText()).trim(), quote.status);
        assert.equal((await page.getByTestId('wizard-line-count').innerText()).trim(), '3');
      }
      const percent = await progress.getAttribute('aria-valuenow');
      assert.match(percent, /^\d+$/);
      assert.ok(Number(percent) <= 100);
      if (quote.status === 'ACCEPTED') assert.equal(percent, '100');
      assert.ok((await progress.getAttribute('aria-valuetext')).includes(percent + '%'));
      assert.deepEqual(errors, []);
      console.log('PASS', label, 'quote', quote.id, percent + '%');
    }
  } finally {
    await browser.close();
  }
}

await verifyDemo();
