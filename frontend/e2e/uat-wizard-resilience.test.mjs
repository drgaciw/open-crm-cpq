import assert from 'node:assert/strict';
import { mkdtemp, rm } from 'node:fs/promises';
import { registerHooks } from 'node:module';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';

// Run the CLI through its first completion check without starting a browser.
export const BASE = 'http://127.0.0.1';
export const installWizardMocks = () => ({});
let page;
export const launch = () => ({ page, browser: { close() {} } });

async function runRecovery(t, mode) {
  const dir = await mkdtemp(join(tmpdir(), 'wizard-recovery-'));
  const harness = new URL(
    './uat-wizard-resilience.mjs?' + mode,
    import.meta.url,
  );
  t.mock.property(process, 'argv', [...process.argv.slice(0, 2), '--dir', dir]);
  const originalAxePath = process.env.AXE_PATH;
  process.env.AXE_PATH = 'mock';
  const hooks = registerHooks({
    resolve(specifier, context, next) {
      if (context.parentURL !== harness.href) return next(specifier, context);
      if (
        specifier === './lib/browser.mjs' ||
        specifier === './uat-cpq-wizard.mjs'
      ) {
        return { url: import.meta.url, shortCircuit: true };
      }
      return next(specifier, context);
    },
  });
  t.after(async () => {
    hooks.deregister();
    if (originalAxePath === undefined) delete process.env.AXE_PATH;
    else process.env.AXE_PATH = originalAxePath;
    await rm(dir, { recursive: true, force: true });
  });

  const events = [];
  const completed = new Error('reached the 100% progress wait');
  const timeout = new Error('Advance stayed disabled');
  let enabled = false;
  const advance = {
    isDisabled: () => !enabled,
    press(key) {
      assert.ok(enabled, 'Enter pressed while Advance was disabled');
      events.push(key);
    },
  };
  const checkbox = {
    isChecked: () => true,
    press(key) {
      events.push(key);
      enabled = mode === 'immediate';
    },
  };
  const layout = {
    evaluate: () => true,
    boundingBox: () => ({ x: 0, y: 0, width: 100, height: 20 }),
  };
  page = {
    on() {},
    goto() {},
    reload() {},
    screenshot() {},
    evaluate: () => true,
    viewportSize: () => ({ height: 900 }),
    getByTestId(id) {
      if (id === 'crm-wizard-refusal') return { waitFor() {} };
      if (id === 'crm-wizard-suppressed') return { getByRole: () => checkbox };
      if (id === 'crm-wizard-advance') return advance;
      assert.fail(id);
    },
    locator(selector) {
      if (selector === 'app-wizard-progress')
        return { ...layout, getAttribute: () => 'blocked' };
      if (selector === 'button[data-testid="crm-wizard-advance"]:enabled') {
        return {
          ...advance,
          async waitFor({ state = 'visible' } = {}) {
            assert.equal(state, 'visible');
            if (enabled) return;
            await Promise.resolve();
            assert.deepEqual(events, ['Space']);
            if (mode === 'never') throw timeout;
            enabled = true;
          },
        };
      }
      if (selector === '[role=progressbar][aria-valuenow="100"]') {
        return {
          waitFor() {
            throw completed;
          },
        };
      }
      return layout;
    },
  };
  const stop = mode === 'never' ? timeout : completed;
  await assert.rejects(import(harness), (error) => error === stop);
  assert.deepEqual(events, mode === 'never' ? ['Space'] : ['Space', 'Enter']);
}

test('CRM waits for Advance to become enabled after Space before Enter', (t) =>
  runRecovery(t, 'delayed'));
test('CRM sends one Enter when Advance is already enabled after Space', (t) =>
  runRecovery(t, 'immediate'));
test('CRM fails without Enter when Advance stays disabled', (t) =>
  runRecovery(t, 'never'));
