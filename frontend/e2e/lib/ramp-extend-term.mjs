/**
 * Pure helpers for e2e/uat-ramp-extend-term.mjs (DRG-635 dated-term browser UAT).
 *
 * No browser, no network, no filesystem: everything here is unit-tested by
 * ramp-extend-term.test.mjs with `node --test`.
 */

const ISO_DATE = /^(\d{4})-(\d{2})-(\d{2})$/;

/** Parse 'YYYY-MM-DD' (or a longer ISO string) into {y, m, d}; throws on anything else. */
export function parseIsoDate(value) {
  const text = typeof value === 'string' ? value.slice(0, 10) : '';
  const match = ISO_DATE.exec(text);
  if (!match) throw new Error(`not an ISO date (YYYY-MM-DD): ${JSON.stringify(value)}`);
  const [y, m, d] = match.slice(1).map(Number);
  const probe = new Date(Date.UTC(y, m - 1, d));
  if (probe.getUTCFullYear() !== y || probe.getUTCMonth() !== m - 1 || probe.getUTCDate() !== d) {
    throw new Error(`not a calendar date: ${text}`);
  }
  return { y, m, d };
}

const pad = (n, width = 2) => String(n).padStart(width, '0');
const toIso = ({ y, m, d }) => `${pad(y, 4)}-${pad(m)}-${pad(d)}`;
const daysInMonth = (y, m) => new Date(Date.UTC(y, m, 0)).getUTCDate();

/**
 * java.time.LocalDate#plusMonths semantics: add whole months, then clamp the day to the
 * last valid day of the target month (Jan 31 + 1 month = Feb 28/29).
 */
export function plusMonths(isoDate, months) {
  if (!Number.isInteger(months)) throw new Error(`months must be an integer: ${months}`);
  const { y, m, d } = parseIsoDate(isoDate);
  const zeroBased = y * 12 + (m - 1) + months;
  const ty = Math.floor(zeroBased / 12);
  const tm = (zeroBased % 12) + 1;
  return toIso({ y: ty, m: tm, d: Math.min(d, daysInMonth(ty, tm)) });
}

/** java.time.LocalDate#minusDays / plusDays for a whole number of days. */
export function plusDays(isoDate, days) {
  if (!Number.isInteger(days)) throw new Error(`days must be an integer: ${days}`);
  const { y, m, d } = parseIsoDate(isoDate);
  const t = new Date(Date.UTC(y, m - 1, d + days));
  return toIso({ y: t.getUTCFullYear(), m: t.getUTCMonth() + 1, d: t.getUTCDate() });
}

/**
 * Inclusive end date of a term, exactly as #772 saves it:
 * `startDate.plusMonths(durationInMonths).minusDays(1)`. Anchored on the ORIGINAL start date,
 * never chained from a previous end date (DATE-1).
 */
export function inclusiveEndDate(startDate, durationInMonths) {
  if (!Number.isInteger(durationInMonths) || durationInMonths < 1) {
    throw new Error(`durationInMonths must be a positive integer: ${durationInMonths}`);
  }
  return plusDays(plusMonths(startDate, durationInMonths), -1);
}

/** Normalise an API/UI date value to 'YYYY-MM-DD', or null when absent/blank. */
export function normalizeDate(value) {
  if (value === null || value === undefined || value === '') return null;
  return toIso(parseIsoDate(String(value)));
}

/** Sum of step months, for "schedule covers the saved term" assertions (DATE-3). */
export function scheduleMonths(steps) {
  return (Array.isArray(steps) ? steps : []).reduce((sum, step) => sum + (Number(step?.months) || 0), 0);
}

export const STATUSES = Object.freeze(['PASS', 'FAIL', 'SKIP', 'BLOCKED', 'INFO']);

/** One console / text-log line: `PASS    J1.extend — detail`. */
export function formatLogLine({ status, id, detail = '' }) {
  if (!STATUSES.includes(status)) throw new Error(`unknown status: ${status}`);
  const text = String(detail ?? '').replace(/\s+/g, ' ').trim();
  return `${status.padEnd(8)}${id}${text ? ` — ${text}` : ''}`;
}

/** Count entries by status. */
export function summarize(entries) {
  const summary = Object.fromEntries(STATUSES.map((s) => [s, 0]));
  for (const e of entries) summary[e.status] = (summary[e.status] ?? 0) + 1;
  return summary;
}

/**
 * Process exit code: 1 when anything FAILed, 2 when nothing failed but something was BLOCKED
 * (the stack or flag was not ready, so this is not PASS evidence), 0 otherwise. SKIP and INFO
 * never fail a run; a run with no PASS at all is treated as BLOCKED.
 */
export function exitCodeFor(entries) {
  const s = summarize(entries);
  if (s.FAIL > 0) return 1;
  if (s.BLOCKED > 0 || s.PASS === 0) return 2;
  return 0;
}

/** Overall verdict string matching exitCodeFor. */
export function verdictFor(entries) {
  return { 0: 'PASS', 1: 'FAIL', 2: 'BLOCKED' }[exitCodeFor(entries)];
}

/** Plain-text evidence log: header lines, one line per entry, then the summary. */
export function renderTextLog({ name, meta = {}, entries }) {
  const lines = [`# ${name}`];
  for (const [key, value] of Object.entries(meta)) {
    lines.push(`# ${key}: ${typeof value === 'string' ? value : JSON.stringify(value)}`);
  }
  lines.push('');
  for (const entry of entries) lines.push(formatLogLine(entry));
  const s = summarize(entries);
  lines.push('');
  lines.push(`verdict ${verdictFor(entries)} — ${STATUSES.map((k) => `${k} ${s[k]}`).join(' · ')}`);
  return `${lines.join('\n')}\n`;
}
