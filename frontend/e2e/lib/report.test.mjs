/**
 * Unit tests for the evidence report. Run with: npm run e2e:test
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import { createReport, residueHint } from './report.mjs';

const quiet = (options = {}) => createReport('unit', { write: false, log: false, ...options });

test('stays backward compatible: pass/fail/info and a failure count from finish', () => {
  const r = quiet();
  r.pass('a');
  r.fail('b', 'boom');
  r.info('c', 'note', 'low');
  assert.deepEqual(r.entries.map((e) => e.status), ['PASS', 'FAIL', 'INFO']);
  assert.equal(r.finish(), 1);
});

test('a failure linked to a hypothesis is expected and does not fail the run', () => {
  const r = quiet();
  r.fail('deals.persist.stage', 'stage dropped', { hypothesis: 'H-CRM-003' });
  assert.equal(r.entries[0].status, 'EXPECTED_FAIL');
  assert.equal(r.entries[0].hypothesis, 'H-CRM-003');
  assert.equal(r.finish(), 0);
});

test('strict mode removes the tolerance for expected failures', () => {
  const r = quiet({ strict: true });
  r.fail('x', 'still broken', { hypothesis: 'H-1' });
  assert.equal(r.finish(), 1);
});

test('blocked, inconclusive and gap never count as failures', () => {
  const r = quiet({ strict: true });
  r.blocked('quotes.submit', 'configuration-engine down');
  r.inconclusive('jev.lead', 'confidence 0.62 < 0.9');
  r.gap('kanban.dnd', 'no drag and drop', { hypothesis: 'H-CRM-005' });
  assert.deepEqual(r.entries.map((e) => e.status), ['BLOCKED', 'INCONCLUSIVE', 'GAP']);
  assert.equal(r.finish(), 0);
});

test('the document summarises counts per outcome and carries residue and extras', () => {
  const r = quiet();
  r.pass('a');
  r.pass('b');
  r.fail('c', 'x');
  r.blocked('d', 'down');
  r.residue({ type: 'lead', id: 7, reason: 'CONVERTED leads cannot be deleted' });
  const doc = r.document({ runId: 'U1' });
  assert.equal(doc.name, 'unit');
  assert.equal(doc.runId, 'U1');
  assert.deepEqual(doc.summary, { PASS: 2, FAIL: 1, BLOCKED: 1 });
  assert.equal(doc.passed, 2);
  assert.equal(doc.failed, 1);
  assert.equal(doc.residue.length, 1);
});

test('evidence paths are recorded on the entry', () => {
  const r = quiet();
  r.fail('x', 'bad', { evidence: { screenshot: 'x.png', url: '/deals' } });
  assert.deepEqual(r.entries[0].evidence, { screenshot: 'x.png', url: '/deals' });
});

test('hypothesisVerdicts maps each linked hypothesis to what the run observed', () => {
  const r = quiet();
  r.fail('c1', 'reproduced', { hypothesis: 'H-1' });
  r.pass('c2', '', { hypothesis: 'H-2' });
  r.blocked('c3', 'env', { hypothesis: 'H-3' });
  assert.deepEqual(r.document().hypothesisVerdicts, {
    'H-1': 'CONFIRMED',
    'H-2': 'REFUTED',
    'H-3': 'BLOCKED',
  });
});

test('residueHint is null when teardown removed everything', () => {
  assert.equal(residueHint([]), null);
});

test('residueHint names what the API would not delete and how to purge it locally', () => {
  const hint = residueHint([
    { type: 'quote', id: 264, path: '/api/v1/quotes/264', reason: 'DELETE /api/v1/quotes/264 -> HTTP 400: {"errorCode":"QUOTE_ACCEPTED_NO_DELETE"}' },
    { type: 'lead', id: 7, reason: 'CONVERTED leads cannot be deleted' },
  ]);
  assert.match(hint, /^2 record\(s\) the API would not delete: quote 264, lead 7\./);
  assert.match(hint, /accepted quotes and their contracts: run scripts\/dev\/purge-uat-residue\.sh --apply/);
});

test('residueHint mentions the purge script only when it can help', () => {
  const hint = residueHint([{ type: 'lead', id: 7, reason: 'CONVERTED leads cannot be deleted' }]);
  assert.equal(hint, '1 record(s) the API would not delete: lead 7.');
});

test('records durationMs metadata on entries across outcomes including zero', () => {
  const r = quiet();
  r.pass('p1', 'ok', { durationMs: 0 });
  r.fail('f1', 'boom', { hypothesis: 'H-1', evidence: { url: '/a' }, durationMs: 145 });
  r.blocked('b1', 'down', { blockedBy: 'p0', durationMs: 12 });
  r.inconclusive('i1', 'unsure', { durationMs: 88 });
  r.gap('g1', 'missing', { hypothesis: 'H-2', durationMs: 5 });
  r.pass('no-time', 'legacy');

  assert.equal(r.entries[0].durationMs, 0);
  assert.equal(r.entries[1].durationMs, 145);
  assert.equal(r.entries[1].hypothesis, 'H-1');
  assert.deepEqual(r.entries[1].evidence, { url: '/a' });
  assert.equal(r.entries[2].durationMs, 12);
  assert.equal(r.entries[2].blockedBy, 'p0');
  assert.equal(r.entries[3].durationMs, 88);
  assert.equal(r.entries[4].durationMs, 5);
  assert.equal(r.entries[4].hypothesis, 'H-2');
  assert.equal('durationMs' in r.entries[5], false);
});

test('document omits slowestChecks when no entries carry numeric durationMs', () => {
  const r = quiet();
  r.pass('a');
  r.fail('b', 'err');
  const doc = r.document();
  assert.equal('slowestChecks' in doc, false);
});

test('document includes top 5 slowestChecks sorted descending with id, status, durationMs', () => {
  const r = quiet();
  r.pass('c1', '', { durationMs: 100 });
  r.fail('c2', 'err', { durationMs: 4200 });
  r.pass('c3', '', { durationMs: 2500 });
  r.blocked('c4', 'down', { durationMs: 3100 });
  r.gap('c5', 'missing', { durationMs: 800 });
  r.inconclusive('c6', 'unsure', { durationMs: 1500 });
  r.pass('c7', '', { durationMs: 50 });
  r.pass('c8', 'untimed');
  r.pass('c9', 'non-numeric', { durationMs: Number.NaN });

  const doc = r.document();
  assert.deepEqual(doc.slowestChecks, [
    { id: 'c2', status: 'FAIL', durationMs: 4200 },
    { id: 'c4', status: 'BLOCKED', durationMs: 3100 },
    { id: 'c3', status: 'PASS', durationMs: 2500 },
    { id: 'c6', status: 'INCONCLUSIVE', durationMs: 1500 },
    { id: 'c5', status: 'GAP', durationMs: 800 },
  ]);
});

test('finish prints a concise one-line Slowest summary when log is true and slowestChecks exist', () => {
  const logged = [];
  const origLog = console.log;
  console.log = (...args) => logged.push(args.join(' '));
  try {
    const r = createReport('unit', { write: false, log: true });
    r.pass('slow.one', '', { durationMs: 4200 });
    r.fail('slow.two', 'bad', { hypothesis: 'H-1', durationMs: 3100 });
    r.pass('fast.one', '', { durationMs: 250 });
    logged.length = 0;

    r.finish();
    assert.equal(logged.length, 1);
    assert.equal(logged[0], 'Slowest: slow.one (4.2s), slow.two (3.1s), fast.one (250ms)');

    const untimed = createReport('unit', { write: false, log: true });
    untimed.pass('plain');
    logged.length = 0;
    untimed.finish();
    assert.equal(logged.length, 0);

    const silent = createReport('unit', { write: false, log: false });
    silent.pass('quiet.one', '', { durationMs: 5000 });
    logged.length = 0;
    silent.finish();
    assert.equal(logged.length, 0);
  } finally {
    console.log = origLog;
  }
});
