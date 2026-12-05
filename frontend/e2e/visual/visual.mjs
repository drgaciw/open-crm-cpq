/**
 * Deterministic visual-regression gate for the CRM webapp. Runs WITHOUT the backend:
 * a built app is served by mock-api.mjs with fixed data, a fixed browser clock, UTC,
 * en-US, a 1440x900 viewport and animations disabled.
 *
 *   npm run visual:build                       # nx build crm --configuration=development
 *   npm run visual:check                       # compare against e2e/visual/baselines
 *   npm run visual:update                      # (re)write baselines; owner sign-off in the PR
 *   node e2e/visual/visual.mjs --self-test     # unit checks for the PNG codec + diff
 *
 * Options:
 *   --update                 write baselines instead of comparing
 *   --check                  compare (default)
 *   --dist <dir>             built app (default dist/apps/crm/browser)
 *   --baselines <dir>        baseline PNGs (default e2e/visual/baselines)
 *   --out <dir>              actual + diff PNGs and report.json (default e2e/visual/out)
 *   --threshold <percent>    max share of differing pixels per screen (default 0.5)
 *   --only <a,b>             limit to named screens
 *   --port <n>               mock server port (default 0 = any free port)
 *   --self-test              run unit checks only (no browser)
 *
 * Env: VISUAL_THRESHOLD (percent), PLAYWRIGHT_CHROME or CHROMIUM_PATH (browser
 * executable). If neither is set and Playwright's bundled Chromium is missing,
 * /usr/bin/google-chrome, /usr/bin/chromium and /usr/bin/chromium-browser are tried.
 *
 * Exit codes: 0 pass / baselines written, 1 regression or missing baseline,
 * 2 harness error (bad args, build missing, browser failed).
 */
import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { startMockServer, DEFAULT_DIST, FIXED_NOW } from './mock-api.mjs';
import { decodePng, encodePng } from './png.mjs';
import { diffImages, isRegression, parseThreshold, DEFAULT_THRESHOLD_PERCENT } from './diff.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));

export const VIEWPORT = { width: 1440, height: 900 };

/** Fixed screen list. `ready` is an optional selector to wait for beyond network idle. */
export const SCREENS = [
  { name: 'dashboard', path: '/dashboard' },
  { name: 'leads', path: '/leads' },
  { name: 'deals', path: '/deals' },
  { name: 'organizations', path: '/organizations' },
  { name: 'contacts', path: '/contacts' },
  { name: 'lead-detail', path: '/leads/1' },
  { name: 'deal-detail', path: '/deals/1' },
  { name: 'organization-detail', path: '/organizations/1' },
  { name: 'contact-detail', path: '/contacts/1' },
  { name: 'quotes', path: '/quotes' },
  { name: 'quote-detail', path: '/quotes/1' },
  { name: 'quote-create', path: '/quotes/new' },
  { name: 'deal-kanban', path: '/deals/kanban' },
  { name: 'approvals', path: '/approvals' },
  { name: 'pricing-simulator', path: '/pricing/simulator' },
];

/** Injected before any app script: freeze motion, carets and scrollbars. */
const FREEZE_CSS = `
*, *::before, *::after {
  animation-duration: 0s !important;
  animation-delay: 0s !important;
  animation-iteration-count: 1 !important;
  transition-duration: 0s !important;
  transition-delay: 0s !important;
  caret-color: transparent !important;
  scroll-behavior: auto !important;
}
::-webkit-scrollbar { display: none !important; }
`;

export function parseArgs(argv, env = process.env) {
  const opts = {
    mode: 'check',
    dist: DEFAULT_DIST,
    baselines: path.join(HERE, 'baselines'),
    out: path.join(HERE, 'out'),
    threshold: env.VISUAL_THRESHOLD ? parseThreshold(env.VISUAL_THRESHOLD) : DEFAULT_THRESHOLD_PERCENT,
    only: null,
    port: 0,
  };
  for (let i = 0; i < argv.length; i++) {
    let flag = argv[i];
    let inline;
    const eq = flag.indexOf('=');
    if (flag.startsWith('--') && eq > 0) [flag, inline] = [flag.slice(0, eq), flag.slice(eq + 1)];
    // Value of a flag: "--x=v" or "--x v".
    const value = () => {
      if (inline !== undefined) return inline;
      const v = argv[i + 1];
      if (v === undefined || v.startsWith('--')) throw new Error(`${flag} needs a value`);
      i++;
      return v;
    };
    switch (flag) {
      case '--update': opts.mode = 'update'; break;
      case '--check': opts.mode = 'check'; break;
      case '--self-test': opts.mode = 'self-test'; break;
      case '--dist': opts.dist = path.resolve(value()); break;
      case '--baselines': opts.baselines = path.resolve(value()); break;
      case '--out': opts.out = path.resolve(value()); break;
      case '--threshold': opts.threshold = parseThreshold(value()); break;
      case '--port': opts.port = Number(value()); break;
      case '--only': opts.only = value().split(',').map((s) => s.trim()).filter(Boolean); break;
      case '--help': case '-h': opts.mode = 'help'; break;
      default: throw new Error(`Unknown argument: ${argv[i]}`);
    }
  }
  if (opts.only) {
    const known = new Set(SCREENS.map((s) => s.name));
    const bad = opts.only.filter((n) => !known.has(n));
    if (bad.length) throw new Error(`Unknown screen(s): ${bad.join(', ')}. Known: ${[...known].join(', ')}`);
  }
  if (!Number.isInteger(opts.port) || opts.port < 0 || opts.port > 65535) throw new Error(`Invalid --port: ${opts.port}`);
  return opts;
}

/**
 * Pick a Chromium executable. Explicit env wins; otherwise Playwright's bundled build
 * when installed; otherwise the first system Chrome/Chromium found.
 * @returns {string|undefined} undefined = use Playwright's bundled browser
 */
export function resolveChromeExecutable({ env = process.env, bundledPath, exists = fs.existsSync } = {}) {
  const explicit = env.PLAYWRIGHT_CHROME?.trim() || env.CHROMIUM_PATH?.trim();
  if (explicit) return explicit;
  if (bundledPath && exists(bundledPath)) return undefined;
  return ['/usr/bin/google-chrome', '/usr/bin/chromium', '/usr/bin/chromium-browser'].find((p) => exists(p));
}

async function capture(opts) {
  const { chromium } = await import('playwright');
  let bundledPath;
  try {
    bundledPath = chromium.executablePath();
  } catch {
    bundledPath = undefined;
  }
  const executablePath = resolveChromeExecutable({ bundledPath });
  const mock = await startMockServer({ dist: opts.dist, port: opts.port });
  const browser = await chromium.launch({
    headless: true,
    ...(executablePath ? { executablePath } : {}),
    args: [
      '--no-sandbox',
      '--disable-dev-shm-usage',
      '--font-render-hinting=none',
      '--disable-lcd-text',
      '--force-color-profile=srgb',
      '--hide-scrollbars',
    ],
  });
  const shots = [];
  try {
    const context = await browser.newContext({
      viewport: VIEWPORT,
      deviceScaleFactor: 1,
      locale: 'en-US',
      timezoneId: 'UTC',
      colorScheme: 'light',
      reducedMotion: 'reduce',
    });
    await context.addInitScript((css) => {
      const apply = () => {
        const style = document.createElement('style');
        style.setAttribute('data-visual-gate', '');
        style.textContent = css;
        (document.head || document.documentElement).appendChild(style);
      };
      if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', apply);
      else apply();
    }, FREEZE_CSS);
    const screens = opts.only ? SCREENS.filter((s) => opts.only.includes(s.name)) : SCREENS;
    for (const screen of screens) {
      const page = await context.newPage();
      // Fixed wall clock: relative dates ("2 days ago") and "today" render identically.
      await page.clock.setFixedTime(new Date(FIXED_NOW));
      const errors = [];
      page.on('pageerror', (e) => errors.push(e.message));
      await page.goto(mock.url + screen.path, { waitUntil: 'networkidle', timeout: 30_000 });
      if (screen.ready) await page.waitForSelector(screen.ready, { timeout: 10_000 });
      await page.evaluate(() => document.fonts?.ready);
      await page.waitForLoadState('networkidle');
      await page.mouse.move(0, 0);
      const png = await page.screenshot({ fullPage: false, animations: 'disabled', caret: 'hide', scale: 'css' });
      shots.push({ ...screen, png, errors });
      await page.close();
    }
  } finally {
    await browser.close();
    await mock.close();
  }
  return { shots, unmatched: [...mock.unmatched].sort() };
}

async function run(opts) {
  if (!fs.existsSync(path.join(opts.dist, 'index.html'))) {
    console.error(`visual: no build at ${opts.dist}. Run: npm run visual:build`);
    return 2;
  }
  const { shots, unmatched } = await capture(opts);
  for (const s of shots) if (s.errors.length) console.warn(`WARN  ${s.name}: page errors: ${s.errors.join(' | ')}`);
  if (unmatched.length) console.warn(`WARN  mock-api had no handler for: ${unmatched.join(', ')}`);

  if (opts.mode === 'update') {
    fs.mkdirSync(opts.baselines, { recursive: true });
    for (const s of shots) {
      const file = path.join(opts.baselines, `${s.name}.png`);
      fs.writeFileSync(file, s.png);
      console.log(`WROTE ${path.relative(process.cwd(), file)}`);
    }
    console.log(`visual: ${shots.length} baseline(s) written. Review them and get owner sign-off in the PR.`);
    return 0;
  }

  fs.mkdirSync(opts.out, { recursive: true });
  // Drop artefacts of earlier runs so out/ only shows this run.
  for (const f of fs.readdirSync(opts.out)) {
    if (f.endsWith('.png') || f === 'report.json') fs.rmSync(path.join(opts.out, f));
  }
  const report = { threshold: opts.threshold, viewport: VIEWPORT, screens: [] };
  let failures = 0;
  for (const s of shots) {
    const baselineFile = path.join(opts.baselines, `${s.name}.png`);
    const actualFile = path.join(opts.out, `${s.name}.actual.png`);
    fs.writeFileSync(actualFile, s.png);
    if (!fs.existsSync(baselineFile)) {
      failures++;
      console.log(`FAIL  ${s.name}: no baseline at ${path.relative(process.cwd(), baselineFile)} (run npm run visual:update)`);
      report.screens.push({ name: s.name, status: 'missing-baseline' });
      continue;
    }
    const result = diffImages(decodePng(fs.readFileSync(baselineFile)), decodePng(s.png));
    const bad = isRegression(result, opts.threshold);
    const entry = {
      name: s.name,
      status: bad ? 'regression' : 'pass',
      diffPixels: result.diffPixels,
      diffPercent: Number(result.diffPercent.toFixed(4)),
      sizeMismatch: result.sizeMismatch,
    };
    if (result.diffPixels > 0) {
      const diffFile = path.join(opts.out, `${s.name}.diff.png`);
      fs.writeFileSync(diffFile, encodePng(result.diff));
      entry.diff = path.relative(process.cwd(), diffFile);
    }
    report.screens.push(entry);
    const pct = `${result.diffPercent.toFixed(3)}%`;
    if (bad) {
      failures++;
      console.log(`FAIL  ${s.name}: ${pct} pixels differ (> ${opts.threshold}%)${result.sizeMismatch ? ', size changed' : ''} -> ${entry.diff}`);
    } else {
      console.log(`PASS  ${s.name}: ${pct} pixels differ`);
    }
  }
  fs.writeFileSync(path.join(opts.out, 'report.json'), JSON.stringify(report, null, 2) + '\n');
  console.log(`visual: ${shots.length - failures}/${shots.length} screens within ${opts.threshold}% (details in ${path.relative(process.cwd(), opts.out)})`);
  return failures ? 1 : 0;
}

function selfTest() {
  const testFile = path.join(HERE, 'visual.test.mjs');
  const r = spawnSync(process.execPath, ['--test', testFile], { stdio: 'inherit' });
  return r.status ?? 2;
}

async function main() {
  let opts;
  try {
    opts = parseArgs(process.argv.slice(2));
  } catch (err) {
    console.error(`visual: ${err.message}`);
    return 2;
  }
  if (opts.mode === 'help') {
    console.log(fs.readFileSync(fileURLToPath(import.meta.url), 'utf8').match(/\/\*\*([\s\S]*?)\*\//)[1].replace(/^ \* ?/gm, ''));
    return 0;
  }
  if (opts.mode === 'self-test') return selfTest();
  try {
    return await run(opts);
  } catch (err) {
    console.error(`visual: ${err.stack || err.message}`);
    return 2;
  }
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  main().then((code) => process.exit(code));
}
