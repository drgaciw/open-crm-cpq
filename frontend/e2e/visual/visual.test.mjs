/**
 * Unit checks for the visual gate (no browser). Run with:
 *   node e2e/visual/visual.mjs --self-test     (or: npm run visual:self-test)
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import zlib from 'node:zlib';
import { resolve } from 'node:path';
import { decodePng, encodePng, crc32 } from './png.mjs';
import { diffImages, isRegression, parseThreshold, DEFAULT_THRESHOLD_PERCENT } from './diff.mjs';
import { handleApi, page, FIXED_NOW, organizations, quotes } from './mock-api.mjs';
import { parseArgs, resolveChromeExecutable, SCREENS, VIEWPORT } from './visual.mjs';

function solid(width, height, [r, g, b, a = 255]) {
  const data = new Uint8Array(width * height * 4);
  for (let i = 0; i < data.length; i += 4) data.set([r, g, b, a], i);
  return { width, height, data };
}

function setPixel(img, x, y, rgba) {
  img.data.set(rgba, (y * img.width + x) * 4);
}

test('crc32 matches the PNG reference value for "IEND"', () => {
  assert.equal(crc32(Buffer.from('IEND')), 0xae426082);
});

test('PNG encode/decode round-trips RGBA pixels exactly', () => {
  const img = solid(7, 5, [10, 20, 30, 255]);
  setPixel(img, 3, 2, [200, 100, 50, 128]);
  const back = decodePng(encodePng(img));
  assert.equal(back.width, 7);
  assert.equal(back.height, 5);
  assert.deepEqual(Buffer.from(back.data), Buffer.from(img.data));
});

test('PNG decoder handles RGB (colour type 2) with every filter type', () => {
  const width = 4;
  const height = 5;
  const bpp = 3;
  const pixels = [];
  for (let y = 0; y < height; y++) for (let x = 0; x < width; x++) pixels.push([x * 40, y * 30, (x + y) * 20]);
  // Encode each row with a different filter (0..4) by hand.
  const rows = [];
  let prev = new Uint8Array(width * bpp);
  for (let y = 0; y < height; y++) {
    const cur = Uint8Array.from(pixels.slice(y * width, y * width + width).flat());
    const filter = y % 5;
    const out = new Uint8Array(cur.length + 1);
    out[0] = filter;
    for (let i = 0; i < cur.length; i++) {
      const a = i >= bpp ? cur[i - bpp] : 0;
      const b = prev[i];
      const c = i >= bpp ? prev[i - bpp] : 0;
      const p = a + b - c;
      const pr = Math.abs(p - a) <= Math.abs(p - b) && Math.abs(p - a) <= Math.abs(p - c) ? a : Math.abs(p - b) <= Math.abs(p - c) ? b : c;
      const pred = [0, a, b, (a + b) >> 1, pr][filter];
      out[i + 1] = (cur[i] - pred) & 0xff;
    }
    rows.push(out);
    prev = cur;
  }
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8;
  ihdr[9] = 2;
  const chunk = (type, data) => {
    const len = Buffer.alloc(4);
    len.writeUInt32BE(data.length);
    const td = Buffer.concat([Buffer.from(type), data]);
    const crc = Buffer.alloc(4);
    crc.writeUInt32BE(crc32(td));
    return Buffer.concat([len, td, crc]);
  };
  const png = Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk('IHDR', ihdr),
    chunk('IDAT', zlib.deflateSync(Buffer.concat(rows.map((r) => Buffer.from(r))))),
    chunk('IEND', Buffer.alloc(0)),
  ]);
  const img = decodePng(png);
  for (let i = 0; i < pixels.length; i++) {
    assert.deepEqual([...img.data.subarray(i * 4, i * 4 + 4)], [...pixels[i], 255], `pixel ${i}`);
  }
});

test('PNG decoder rejects non-PNG input', () => {
  assert.throws(() => decodePng(Buffer.from('not a png at all')), /not a PNG/);
});

test('identical images have zero diff and are not a regression', () => {
  const a = solid(10, 10, [255, 255, 255]);
  const r = diffImages(a, solid(10, 10, [255, 255, 255]));
  assert.equal(r.diffPixels, 0);
  assert.equal(r.diffPercent, 0);
  assert.equal(isRegression(r), false);
});

test('changes within the channel tolerance are ignored (anti-aliasing noise)', () => {
  const a = solid(10, 10, [100, 100, 100]);
  const b = solid(10, 10, [110, 92, 100]);
  assert.equal(diffImages(a, b).diffPixels, 0);
  assert.equal(diffImages(a, b, { channelTolerance: 0 }).diffPixels, 100);
});

test('counts differing pixels and paints them magenta in the diff image', () => {
  const a = solid(10, 10, [255, 255, 255]);
  const b = solid(10, 10, [255, 255, 255]);
  setPixel(b, 2, 3, [6, 106, 254, 255]);
  const r = diffImages(a, b);
  assert.equal(r.diffPixels, 1);
  assert.equal(r.diffPercent, 1);
  assert.deepEqual([...r.diff.data.subarray((3 * 10 + 2) * 4, (3 * 10 + 2) * 4 + 4)], [255, 0, 255, 255]);
  // Unchanged pixel is a light grey context pixel, not magenta.
  assert.notDeepEqual([...r.diff.data.subarray(0, 4)], [255, 0, 255, 255]);
});

test('threshold: default is 0.5% and is exclusive', () => {
  assert.equal(DEFAULT_THRESHOLD_PERCENT, 0.5);
  const a = solid(20, 10, [0, 0, 0]); // 200 px: 1 px = 0.5%
  const b = solid(20, 10, [0, 0, 0]);
  setPixel(b, 0, 0, [255, 255, 255, 255]);
  const r = diffImages(a, b);
  assert.equal(r.diffPercent, 0.5);
  assert.equal(isRegression(r), false, 'exactly at threshold passes');
  setPixel(b, 1, 0, [255, 255, 255, 255]);
  assert.equal(isRegression(diffImages(a, b)), true, 'above threshold fails');
  assert.equal(isRegression(diffImages(a, b), 5), false, 'custom threshold');
});

test('size changes always regress and count the non-overlapping area', () => {
  const r = diffImages(solid(10, 10, [0, 0, 0]), solid(10, 12, [0, 0, 0]));
  assert.equal(r.sizeMismatch, true);
  assert.equal(r.height, 12);
  assert.equal(r.diffPixels, 20);
  assert.equal(isRegression(r, 100), true);
});

test('diff rejects malformed images', () => {
  assert.throws(() => diffImages({ width: 2, height: 2, data: new Uint8Array(3) }, solid(2, 2, [0, 0, 0])), /baseline/);
});

test('parseThreshold accepts "0.5" and "1%", rejects junk', () => {
  assert.equal(parseThreshold('0.5'), 0.5);
  assert.equal(parseThreshold('1%'), 1);
  assert.throws(() => parseThreshold('abc'));
  assert.throws(() => parseThreshold('-1'));
  assert.throws(() => parseThreshold('101'));
});

test('parseArgs: modes, values and validation', () => {
  const env = {};
  assert.equal(parseArgs([], env).mode, 'check');
  assert.equal(parseArgs(['--update'], env).mode, 'update');
  assert.equal(parseArgs(['--self-test'], env).mode, 'self-test');
  assert.equal(parseArgs(['--threshold', '1.5'], env).threshold, 1.5);
  assert.equal(parseArgs(['--threshold=2'], env).threshold, 2);
  assert.equal(parseArgs([], { VISUAL_THRESHOLD: '0.25' }).threshold, 0.25);
  assert.deepEqual(parseArgs(['--only', 'leads,deals'], env).only, ['leads', 'deals']);
  assert.equal(parseArgs(['--dist', '/tmp/x'], env).dist, resolve('/tmp/x'));
  assert.throws(() => parseArgs(['--only', 'nope'], env), /Unknown screen/);
  assert.throws(() => parseArgs(['--bogus'], env), /Unknown argument/);
  assert.throws(() => parseArgs(['--dist'], env), /needs a value/);
});

test('screen list and viewport are fixed', () => {
  assert.deepEqual(VIEWPORT, { width: 1440, height: 900 });
  assert.deepEqual(
    SCREENS.map((s) => s.path),
    ['/dashboard', '/leads', '/deals', '/organizations', '/contacts', '/leads/1', '/deals/1', '/organizations/1',
      '/contacts/1', '/quotes', '/quotes/1', '/quotes/new', '/deals/kanban', '/approvals', '/pricing/simulator'],
  );
  assert.equal(new Set(SCREENS.map((s) => s.name)).size, SCREENS.length, 'unique baseline names');
});

test('browser resolution: env override, bundled browser, then system Chrome', () => {
  assert.equal(resolveChromeExecutable({ env: { PLAYWRIGHT_CHROME: '/opt/c' }, exists: () => false }), '/opt/c');
  assert.equal(resolveChromeExecutable({ env: { CHROMIUM_PATH: '/opt/d' }, exists: () => false }), '/opt/d');
  assert.equal(resolveChromeExecutable({ env: {}, bundledPath: '/pw/chrome', exists: (p) => p === '/pw/chrome' }), undefined);
  assert.equal(
    resolveChromeExecutable({ env: {}, bundledPath: '/pw/chrome', exists: (p) => p === '/usr/bin/google-chrome' }),
    '/usr/bin/google-chrome',
  );
  assert.equal(resolveChromeExecutable({ env: {}, exists: () => false }), undefined);
});

test('mock API: envelopes, pagination and fixed timestamps', () => {
  const list = handleApi('GET', '/api/v1/leads', new URLSearchParams('page=0&size=5'));
  assert.equal(list.status, 200);
  assert.equal(list.body.success, true);
  assert.equal(list.body.timestamp, FIXED_NOW);
  assert.equal(list.body.data.length, 5);
  assert.deepEqual(list.body.pagination, { page: 0, size: 5, totalElements: 6, totalPages: 2, hasNext: true, hasPrevious: false });

  const detail = handleApi('GET', '/api/v1/deals/1');
  assert.equal(detail.body.data.id, 1);
  assert.equal(detail.body.pagination, undefined);

  const missing = handleApi('GET', '/api/v1/contacts/999');
  assert.equal(missing.status, 404);
  assert.equal(missing.body.success, false);

  const pipeline = handleApi('GET', '/api/v1/deals/pipeline').body.data;
  assert.ok(Array.isArray(pipeline) && pipeline.every((s) => typeof s.count === 'number'));

  assert.equal(handleApi('POST', '/api/v1/leads').status, 405);
  assert.equal(handleApi('GET', '/api/v1/unknown-thing').unmatched, true);
  assert.deepEqual(page([]).pagination.totalPages, 1);
});

test('mock API: quotes match accounts by canonical uuid; approvals and contracts are empty', () => {
  const org = organizations[0];
  assert.match(org.uuid, /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/);
  const related = handleApi('GET', '/api/v1/quotes', new URLSearchParams({ customerExternalId: org.uuid })).body.data;
  assert.deepEqual(related.map((q) => q.id), [1]);
  assert.equal(handleApi('GET', '/api/v1/quotes').body.data.length, quotes.length);
  assert.equal(handleApi('GET', '/api/v1/quotes/2').body.data.quoteNumber, 'Q-2026-0002');
  assert.deepEqual(handleApi('GET', '/api/v1/quotes/approvals/pending').body.data, []);
  assert.deepEqual(handleApi('GET', '/api/v1/subscriptions').body.data, []);
});

test('visual fixtures serve the role-scoped inbox and seller readiness', () => {
  assert.deepEqual(handleApi('GET', '/api/v1/quotes/approvals/inbox').body.data, []);
  const readiness = handleApi('GET', '/api/v1/deals/analytics/readiness').body.data;
  assert.equal(readiness.forecastProbabilityUnchanged, true);
  assert.deepEqual(readiness.assessments, []);
});

test('mock API output is deterministic across calls', () => {
  const a = JSON.stringify(handleApi('GET', '/api/v1/organizations/1'));
  const b = JSON.stringify(handleApi('GET', '/api/v1/organizations/1'));
  assert.equal(a, b);
});
