/**
 * Shared browser bootstrap for the e2e scripts.
 *
 * Previously each script launched chromium itself, and uat-crm-smoke.mjs hardcoded
 * `executablePath: '/usr/bin/chromium'` — a Linux path that cannot resolve on a
 * Windows or macOS host. Executable resolution now honors explicit CHROMIUM_PATH
 * first, then Playwright's bundled default when present on disk, and otherwise
 * falls back deterministically to the newest cached ms-playwright Chromium binary.
 */
import fs from 'node:fs';
import os from 'node:os';
import nodePath from 'node:path';
import { chromium } from 'playwright';

/**
 * Base URL of the Angular dev server. Scripts must not hardcode this.
 *
 * Defaults to `localhost` rather than `127.0.0.1` deliberately: the Angular dev
 * server frequently binds IPv6-only (`::1`), which a literal IPv4 address cannot
 * reach. `localhost` resolves to whichever stack is actually listening.
 */
export const BASE = process.env.UAT_BASE_URL || 'http://localhost:4200';

/** Default per-action timeout; generous because the stack may be cold-starting. */
const DEFAULT_TIMEOUT_MS = Number(process.env.UAT_TIMEOUT_MS) || 30000;

const RELATIVE_BINARIES = {
  win32: {
    chromium: [
      ['chrome-win64', 'chrome.exe'],
      ['chrome-win', 'chrome.exe'],
    ],
    headless_shell: [
      ['chrome-headless-shell-win64', 'chrome-headless-shell.exe'],
      ['chrome-win', 'headless_shell.exe'],
    ],
  },
  darwin: {
    chromium: [
      ['chrome-mac-arm64', 'Google Chrome for Testing.app', 'Contents', 'MacOS', 'Google Chrome for Testing'],
      ['chrome-mac-x64', 'Google Chrome for Testing.app', 'Contents', 'MacOS', 'Google Chrome for Testing'],
      ['chrome-mac-arm64', 'Chromium.app', 'Contents', 'MacOS', 'Chromium'],
      ['chrome-mac-x64', 'Chromium.app', 'Contents', 'MacOS', 'Chromium'],
      ['chrome-mac', 'Chromium.app', 'Contents', 'MacOS', 'Chromium'],
    ],
    headless_shell: [
      ['chrome-headless-shell-mac-arm64', 'chrome-headless-shell'],
      ['chrome-headless-shell-mac-x64', 'chrome-headless-shell'],
      ['chrome-mac', 'headless_shell'],
    ],
  },
  linux: {
    chromium: [
      ['chrome-linux64', 'chrome'],
      ['chrome-linux', 'chrome'],
    ],
    headless_shell: [
      ['chrome-headless-shell-linux64', 'chrome-headless-shell'],
      ['chrome-linux', 'headless_shell'],
    ],
  },
};

function findBinaryInDir(revDir, kind, platform, pathApi, existsSync) {
  const table = RELATIVE_BINARIES[platform] || RELATIVE_BINARIES.linux;
  for (const segments of table[kind]) {
    const candidate = pathApi.join(revDir, ...segments);
    if (existsSync(candidate)) return candidate;
  }
  return undefined;
}

function defaultCacheDirs({ defaultCacheDir, env, platform, homedir, pathApi }) {
  const dirs = [];
  const add = (dir) => {
    const trimmed = dir?.trim();
    if (trimmed && !dirs.includes(trimmed)) dirs.push(trimmed);
  };

  add(defaultCacheDir);
  if (env.PLAYWRIGHT_BROWSERS_PATH && env.PLAYWRIGHT_BROWSERS_PATH.trim() !== '0') {
    add(env.PLAYWRIGHT_BROWSERS_PATH);
  }
  if (platform === 'win32') {
    const localAppData = env.LOCALAPPDATA?.trim() || pathApi.join(homedir, 'AppData', 'Local');
    add(pathApi.join(localAppData, 'ms-playwright'));
  } else if (platform === 'darwin') {
    add(pathApi.join(homedir, 'Library', 'Caches', 'ms-playwright'));
  } else {
    const xdgCache = env.XDG_CACHE_HOME?.trim() || pathApi.join(homedir, '.cache');
    add(pathApi.join(xdgCache, 'ms-playwright'));
  }
  return dirs;
}

/**
 * Resolve which Chromium executable to pass to `chromium.launch()`.
 *
 * Returns `undefined` when Playwright's own bundled default should be used
 * (either because it exists on disk, or because no cached fallback was found).
 *
 * Precedence:
 *  1. Explicit `env.CHROMIUM_PATH` (always respected verbatim when non-blank).
 *  2. Playwright's default executable when present on disk.
 *  3. Newest installed `chromium-*` / `chromium_headless_shell-*` binary in the
 *     local `ms-playwright` cache (skipping headless shell for headed launches).
 *
 * @param {object} [options]
 * @param {boolean} [options.headless=true]
 * @param {Record<string, string|undefined>} [options.env]
 * @param {string} [options.platform]
 * @param {string} [options.homedir]
 * @param {() => string} [options.getDefaultExecutablePath]
 * @param {(p: string) => boolean} [options.existsSync]
 * @param {(p: string, opts: {withFileTypes: true}) => Array<{name: string, isDirectory: () => boolean}>} [options.readdirSync]
 * @returns {string | undefined}
 */
export function resolveChromiumExecutable({
  headless = true,
  env = process.env,
  platform = process.platform,
  homedir = os.homedir(),
  getDefaultExecutablePath = () => chromium.executablePath(),
  existsSync = fs.existsSync,
  readdirSync = fs.readdirSync,
} = {}) {
  const explicit = env.CHROMIUM_PATH?.trim();
  if (explicit) return explicit;

  const pathApi = platform === 'win32' ? nodePath.win32 : nodePath.posix;

  let defaultPath;
  try {
    defaultPath = getDefaultExecutablePath()?.trim() || undefined;
  } catch {
    defaultPath = undefined;
  }

  const revMatch = defaultPath?.match(/^(.*)[\\/]chromium-(\d+)[\\/]/);
  const defaultCacheDir = revMatch ? revMatch[1] : undefined;
  const expectedRev = revMatch ? Number(revMatch[2]) : undefined;

  if (expectedRev !== undefined && defaultCacheDir) {
    if (headless) {
      const expectedShellDir = pathApi.join(defaultCacheDir, `chromium_headless_shell-${expectedRev}`);
      if (findBinaryInDir(expectedShellDir, 'headless_shell', platform, pathApi, existsSync)) {
        return undefined;
      }
      if (defaultPath && existsSync(defaultPath)) {
        return defaultPath;
      }
    } else if (defaultPath && existsSync(defaultPath)) {
      return undefined;
    }
  } else if (defaultPath && existsSync(defaultPath)) {
    return undefined;
  }

  for (const cacheDir of defaultCacheDirs({ defaultCacheDir, env, platform, homedir, pathApi })) {
    let entries;
    try {
      entries = readdirSync(cacheDir, { withFileTypes: true });
    } catch {
      continue;
    }

    const candidates = [];
    for (const entry of entries) {
      if (!entry.isDirectory()) continue;
      const fullMatch = entry.name.match(/^chromium-(\d+)$/);
      if (fullMatch) {
        candidates.push({ kind: 'chromium', rev: Number(fullMatch[1]), dir: pathApi.join(cacheDir, entry.name) });
        continue;
      }
      if (headless) {
        const shellMatch = entry.name.match(/^chromium_headless_shell-(\d+)$/);
        if (shellMatch) {
          candidates.push({ kind: 'headless_shell', rev: Number(shellMatch[1]), dir: pathApi.join(cacheDir, entry.name) });
        }
      }
    }

    candidates.sort((a, b) => {
      if (b.rev !== a.rev) return b.rev - a.rev;
      if (a.kind === b.kind) return 0;
      return a.kind === 'chromium' ? -1 : 1;
    });

    for (const candidate of candidates) {
      const bin = findBinaryInDir(candidate.dir, candidate.kind, platform, pathApi, existsSync);
      if (bin) return bin;
    }
  }

  return undefined;
}

/**
 * Launch chromium and open one page.
 * @param {object} [options]
 * @param {boolean} [options.headless]
 * @param {number} [options.timeoutMs]
 * @param {{width:number,height:number}} [options.viewport]
 * @param {string[]} [options.extraArgs] Appended to the baseline chromium flags.
 * @param {object} [options.contextOptions] Passed to newContext (e.g. ignoreHTTPSErrors).
 * @returns {Promise<{browser:import('playwright').Browser, context:import('playwright').BrowserContext, page:import('playwright').Page}>}
 */
export async function launch({
  headless = process.env.UAT_HEADED !== '1',
  timeoutMs = DEFAULT_TIMEOUT_MS,
  viewport = { width: 1400, height: 900 },
  extraArgs = [],
  contextOptions = {},
  _chromium = chromium,
  _resolveExecutable = resolveChromiumExecutable,
} = {}) {
  const executablePath = _resolveExecutable({ headless });
  const browser = await _chromium.launch({
    headless,
    ...(executablePath ? { executablePath } : {}),
    args: ['--no-sandbox', '--disable-dev-shm-usage', ...extraArgs],
  });
  const context = await browser.newContext({ viewport, ...contextOptions });
  const page = await context.newPage();
  page.setDefaultTimeout(timeoutMs);
  return { browser, context, page };
}

/**
 * Navigate to an app-relative path and settle. Network-idle is best-effort: the
 * CPQ services are often down during CRM-only UAT, so a pending XHR is expected.
 */
export async function goto(page, path, { waitUntil = 'domcontentloaded' } = {}) {
  await page.goto(`${BASE}${path}`, { waitUntil });
  await page.waitForLoadState('networkidle').catch(() => {});
}
