/**
 * Unit tests for the DRG-635 dated-term UAT helpers. Run with: npm run e2e:test
 * (or `node --test e2e/lib/ramp-extend-term.test.mjs`). No browser is launched.
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import {
  exitCodeFor,
  formatLogLine,
  inclusiveEndDate,
  normalizeDate,
  parseIsoDate,
  plusDays,
  plusMonths,
  renderTextLog,
  scheduleMonths,
  summarize,
  verdictFor,
} from './ramp-extend-term.mjs';

test('plusMonths matches java.time.LocalDate#plusMonths, clamping to month end', () => {
  assert.equal(plusMonths('2026-01-31', 1), '2026-02-28');
  assert.equal(plusMonths('2028-01-31', 1), '2028-02-29');
  assert.equal(plusMonths('2028-02-29', 12), '2029-02-28');
  assert.equal(plusMonths('2028-02-29', 48), '2032-02-29');
  assert.equal(plusMonths('2026-11-15', 2), '2027-01-15');
  assert.equal(plusMonths('2026-03-31', -1), '2026-02-28');
});

test('plusDays crosses month, year and leap boundaries', () => {
  assert.equal(plusDays('2026-03-01', -1), '2026-02-28');
  assert.equal(plusDays('2028-03-01', -1), '2028-02-29');
  assert.equal(plusDays('2027-01-01', -1), '2026-12-31');
});

test('inclusiveEndDate = start.plusMonths(n).minusDays(1) (DATE-1)', () => {
  assert.equal(inclusiveEndDate('2026-01-01', 36), '2028-12-31');
  assert.equal(inclusiveEndDate('2026-01-01', 38), '2029-02-28');
  assert.equal(inclusiveEndDate('2026-01-31', 1), '2026-02-27');
  assert.equal(inclusiveEndDate('2028-02-29', 12), '2029-02-27');
});

test('default leap-day fixture: 36/38/40/42 months anchor on the original start, not the old end', () => {
  const start = '2028-02-29';
  assert.equal(inclusiveEndDate(start, 36), '2031-02-27');
  assert.equal(inclusiveEndDate(start, 38), '2031-04-28');
  assert.equal(inclusiveEndDate(start, 40), '2031-06-28');
  assert.equal(inclusiveEndDate(start, 42), '2031-08-28');
  // A chained implementation (old end + added months) would give a different, wrong answer.
  assert.notEqual(plusMonths(inclusiveEndDate(start, 36), 2), inclusiveEndDate(start, 38));
});

test('inclusiveEndDate rejects non-positive or fractional terms', () => {
  assert.throws(() => inclusiveEndDate('2026-01-01', 0), /positive integer/);
  assert.throws(() => inclusiveEndDate('2026-01-01', 1.5), /positive integer/);
});

test('parseIsoDate rejects malformed and impossible dates', () => {
  assert.throws(() => parseIsoDate('2026-2-1'), /ISO date/);
  assert.throws(() => parseIsoDate('2027-02-29'), /calendar date/);
  assert.throws(() => parseIsoDate(null), /ISO date/);
  assert.deepEqual(parseIsoDate('2028-02-29T00:00:00Z'), { y: 2028, m: 2, d: 29 });
});

test('normalizeDate maps blanks to null and trims timestamps', () => {
  assert.equal(normalizeDate(undefined), null);
  assert.equal(normalizeDate(''), null);
  assert.equal(normalizeDate(null), null);
  assert.equal(normalizeDate('2031-04-28T00:00:00'), '2031-04-28');
});

test('scheduleMonths sums step months and tolerates missing input', () => {
  assert.equal(scheduleMonths([{ months: 12 }, { months: 12 }, { months: 12 }, { months: 2 }]), 38);
  assert.equal(scheduleMonths(undefined), 0);
});

test('formatLogLine pads status and collapses whitespace', () => {
  assert.equal(formatLogLine({ status: 'PASS', id: 'J1.extend', detail: 'a\n  b' }), 'PASS    J1.extend — a b');
  assert.equal(formatLogLine({ status: 'SKIP', id: 'J5' }), 'SKIP    J5');
  assert.throws(() => formatLogLine({ status: 'OK', id: 'x' }), /unknown status/);
});

test('exit code: FAIL=1, BLOCKED or no PASS=2, otherwise 0; SKIP never fails', () => {
  const e = (...statuses) => statuses.map((status, i) => ({ status, id: `c${i}` }));
  assert.equal(exitCodeFor(e('PASS', 'SKIP', 'INFO')), 0);
  assert.equal(exitCodeFor(e('PASS', 'FAIL', 'BLOCKED')), 1);
  assert.equal(exitCodeFor(e('PASS', 'BLOCKED')), 2);
  assert.equal(exitCodeFor(e('SKIP', 'INFO')), 2);
  assert.equal(exitCodeFor([]), 2);
  assert.equal(verdictFor(e('PASS')), 'PASS');
  assert.equal(verdictFor(e('FAIL')), 'FAIL');
  assert.equal(verdictFor(e('BLOCKED')), 'BLOCKED');
});

test('renderTextLog lists meta, entries and a verdict line', () => {
  const entries = [
    { status: 'PASS', id: 'J1', detail: 'ok' },
    { status: 'SKIP', id: 'J5', detail: 'no preview path' },
  ];
  const text = renderTextLog({ name: 'uat-ramp-extend-term', meta: { quoteId: 7 }, entries });
  assert.match(text, /^# uat-ramp-extend-term\n# quoteId: 7\n/);
  assert.match(text, /PASS {4}J1 — ok/);
  assert.match(text, /verdict PASS — PASS 1 · FAIL 0 · SKIP 1 · BLOCKED 0 · INFO 0\n$/);
  assert.deepEqual(summarize(entries), { PASS: 1, FAIL: 0, SKIP: 1, BLOCKED: 0, INFO: 0 });
});
