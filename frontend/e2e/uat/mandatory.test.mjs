import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createReport } from '../lib/report.mjs';
import { required, mandatoryCompletion, requestEvidence } from './mandatory.mjs';

const pass = (id) => ({ id, status: 'PASS' });
test('only a single explicit pass per required workflow completes a run', () => {
  assert.deepEqual(
    required,
    Array.from({ length: 14 }, (_, i) => 'UAT-' + String(i + 1).padStart(2, '0')),
  );
  const complete = required.map(pass);
  assert.deepEqual(mandatoryCompletion(complete), { required: 14, passed: 14, incomplete: [] });
  for (const status of ['FAIL', 'BLOCKED', 'GAP', 'EXPECTED_FAIL', 'INFO', 'INCONCLUSIVE']) {
    const entries = [...complete.slice(1), { id: 'UAT-01', status }];
    assert.deepEqual(mandatoryCompletion(entries).incomplete, ['UAT-01']);
    assert.deepEqual(mandatoryCompletion([...entries, pass('UAT-01')]).incomplete, ['UAT-01']);
  }
  assert.deepEqual(mandatoryCompletion([...complete.slice(1), pass('UAT-01.seed')]).incomplete, ['UAT-01']);
  assert.deepEqual(mandatoryCompletion([...complete, complete[0]]).incomplete, ['UAT-01']);
});
test('a strict report with no failures can still be incomplete', () => {
  const report = createReport('blocked', { strict: true, write: false, log: false });
  report.blocked('UAT-02');
  assert.equal(report.finish(), 0);
  assert.equal(mandatoryCompletion(report.entries).passed, 0);
});
test('request evidence omits query strings, identifiers, headers, request and response bodies', () => {
  assert.deepEqual(
    requestEvidence('GET', 'http://localhost:64000/api/v1/quotes/913/approvals?access_token=private', 403),
    { method: 'GET', resource: 'quotes', status: 403 },
  );
  assert.equal(requestEvidence('GET', 'http://localhost/private', 200), undefined);
});

test('the live registry covers every required ID once and all prerequisites precede their consumers', async () => {
  const { live } = await import('./workflows/contracts.mjs');
  const seen = [];
  for (const [id, gates, run] of live) {
    for (const gate of gates.split(' ').filter((value) => value.startsWith('UAT-'))) assert.ok(seen.includes(gate));
    assert.equal(typeof run, 'function');
    seen.push(id);
  }
  assert.deepEqual(seen, required);
});

test('authenticated evidence can resolve only the three dev identity blocks', async () => {
  const { combine } = await import('./completion.mjs');
  const auth = ['UAT-04', 'UAT-10', 'UAT-14'].map(pass);
  const dev = required.map(id => auth.some(a => a.id === id) ? { id, status: 'BLOCKED' } : pass(id));
  const extra = [pass('resilience')];
  const run = (entries, signed) => combine([...entries, ...extra], signed, ['resilience']);
  assert.equal(run(dev, auth).passed, 14);
  assert.throws(() => run(dev, auth.slice(1)));
  assert.throws(() => run(dev, [...auth, auth[0]]));
  assert.throws(() => run(dev.map(e => e.id === 'UAT-04' ? { ...e, status: 'FAIL' } : e), auth));
  assert.throws(() => run(dev.slice(1), auth));
  assert.throws(() => combine(dev, auth, ['resilience']));
});
