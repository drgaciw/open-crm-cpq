/** Run the real Angular specs against isolated variants without rewriting application files. */
import { cpSync, mkdirSync, mkdtempSync, readFileSync, realpathSync, rmSync, writeFileSync } from 'node:fs';
import { join, resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';
import assert from 'node:assert/strict';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const source = join(root, 'libs/shared/ui');
const parent = join(root, '.ci-tmp');
mkdirSync(parent, { recursive: true });
const tmp = mkdtempSync(join(parent, 'wizard-mutations-'));
const project = join(tmp, 'ui');
const probes = [
  ['baseline', '', ''],
  ['closed', "state: 'closed'", "state: 'complete'"],
  ['active', " : 'active'", " : 'complete'"],
  ['blocker', 'notice && percent === 100', 'notice && percent > 100'],
  ['percent', '[value]="info.percent"', '[value]="0"'],
  ['announce', 'aria-atomic="true"', 'aria-atomic="false"'],
];

try {
  for (const file of ['vite.config.mts', 'tsconfig.json', 'tsconfig.spec.json', 'tsconfig.lib.json', 'src/test-setup.ts']) {
    cpSync(join(source, file), join(project, file));
  }
  const component = 'wizard-progress.component.ts';
  const original = readFileSync(join(source, 'src/lib/wizard-progress', component), 'utf8');
  for (const [id, from, to] of probes) {
    const variant = join(project, 'src', id);
    cpSync(join(source, 'src/lib/wizard-progress'), variant, { recursive: true });
    if (id === 'baseline') continue;
    assert.equal(original.split(from).length, 2, 'Expected one mutation site for ' + id);
    writeFileSync(join(variant, component), original.replace(from, to));
  }
  const report = join(tmp, 'results.json');
  const run = spawnSync(process.execPath, [join(root, 'node_modules/vitest/vitest.mjs'), 'run',
    '--config', join(project, 'vite.config.mts'), '--maxWorkers=1', '--no-cache',
    '--reporter=json', '--outputFile=' + report], { cwd: root, encoding: 'utf8' });
  if (run.error) throw run.error;
  let results;
  try { results = JSON.parse(readFileSync(report, 'utf8')).testResults; }
  catch (error) { console.error(run.stdout, run.stderr); throw error; }
  const survivors = [];
  for (const [id] of probes) {
    const tests = results.find(row => row.name.replaceAll('\\', '/').includes('/src/' + id + '/'))?.assertionResults;
    assert.ok(tests?.length, 'Missing tests for ' + id);
    const failed = tests.filter(test => test.status === 'failed');
    if (id === 'baseline') assert.ok(tests.every(test => test.status === 'passed'), 'Baseline failed');
    else if (!failed.length) survivors.push(id);
    else for (const test of failed) assert.match(test.failureMessages.join(' '), /AssertionError|expected .* to /i);
    console.log(id, failed.length ? 'killed' : id === 'baseline' ? 'passed' : 'survived');
  }
  assert.deepEqual(survivors, [], 'Surviving mutations');
} finally {
  if (dirname(realpathSync(tmp)) === realpathSync(parent)) rmSync(tmp, { recursive: true });
}
