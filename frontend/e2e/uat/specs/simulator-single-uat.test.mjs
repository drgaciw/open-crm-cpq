import assert from 'node:assert/strict';
import { test } from 'node:test';
import { runSimulatorSingleUat } from './simulator-single-uat.mjs';

test('runSimulatorSingleUat rejects missing, shared or non-isolated origins before browser launch', async () => {
  for (const baseUrl of [
    undefined,
    'http://localhost:14171',
    'http://127.0.0.1',
    'http://127.0.0.1:4200',
    'http://127.0.0.1:8080',
    'http://127.0.0.1:8081',
    'http://127.0.0.1:14171/api',
    'http://127.0.0.1:14171?query',
    'http://synthetic:synthetic@127.0.0.1:14171',
    'http://example.invalid:14171',
  ]) {
    await assert.rejects(
      runSimulatorSingleUat({ baseUrl }),
      /explicit origin of an owned, isolated/,
    );
  }
});

test('runSimulatorSingleUat rejects unknown engine or case selections before browser launch', async () => {
  const baseUrl = 'http://127.0.0.1:14171';
  await assert.rejects(
    runSimulatorSingleUat({ baseUrl, engine: 'unknown' }),
    /Unknown Playwright engine/,
  );
  await assert.rejects(
    runSimulatorSingleUat({ baseUrl, caseIds: ['missing'] }),
    /Unknown or empty case selection/,
  );
});
