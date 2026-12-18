/**
 * Unit tests for browser executable resolution and launch wiring.
 * Run with: node --test e2e/lib/browser.test.mjs
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import { launch, resolveChromiumExecutable } from './browser.mjs';

/** Build an in-memory filesystem view (directories -> dirents, files -> exists). */
function fakeFs({ files = [], dirs = {} } = {}) {
  const fileSet = new Set(files);
  return {
    existsSync: (p) => fileSet.has(p),
    readdirSync: (dir) => {
      if (!(dir in dirs)) {
        const err = new Error(`ENOENT: no such file or directory, scandir '${dir}'`);
        err.code = 'ENOENT';
        throw err;
      }
      return dirs[dir].map((entry) =>
        typeof entry === 'string'
          ? { name: entry, isDirectory: () => true }
          : entry
      );
    },
  };
}

test('respects explicit CHROMIUM_PATH first without probing Playwright or cache', () => {
  let defaultChecked = false;
  const resolved = resolveChromiumExecutable({
    headless: true,
    env: { CHROMIUM_PATH: '  C:\\custom\\chrome.exe  ' },
    platform: 'win32',
    getDefaultExecutablePath: () => {
      defaultChecked = true;
      return 'C:\\Users\\dev\\AppData\\Local\\ms-playwright\\chromium-1255\\chrome-win64\\chrome.exe';
    },
    ...fakeFs(),
  });
  assert.equal(resolved, 'C:\\custom\\chrome.exe');
  assert.equal(defaultChecked, false);
});

test('treats blank CHROMIUM_PATH as unset and lets Playwright use its default when expected headless shell exists', () => {
  const cacheDir = 'C:\\Users\\dev\\AppData\\Local\\ms-playwright';
  const expectedShell = `${cacheDir}\\chromium_headless_shell-1255\\chrome-headless-shell-win64\\chrome-headless-shell.exe`;
  const resolved = resolveChromiumExecutable({
    headless: true,
    env: { CHROMIUM_PATH: '   ', LOCALAPPDATA: 'C:\\Users\\dev\\AppData\\Local' },
    platform: 'win32',
    getDefaultExecutablePath: () => `${cacheDir}\\chromium-1255\\chrome-win64\\chrome.exe`,
    ...fakeFs({ files: [expectedShell] }),
  });
  assert.equal(resolved, undefined);
});

test('uses Playwright default full chromium for headless when expected revision full binary exists but headless shell is missing', () => {
  const cacheDir = 'C:\\Users\\dev\\AppData\\Local\\ms-playwright';
  const expectedChrome = `${cacheDir}\\chromium-1255\\chrome-win64\\chrome.exe`;
  const resolved = resolveChromiumExecutable({
    headless: true,
    env: { LOCALAPPDATA: 'C:\\Users\\dev\\AppData\\Local' },
    platform: 'win32',
    getDefaultExecutablePath: () => expectedChrome,
    ...fakeFs({ files: [expectedChrome] }),
  });
  assert.equal(resolved, expectedChrome);
});

test('lets Playwright use its default when headed and default executable exists on disk', () => {
  const cacheDir = 'C:\\Users\\dev\\AppData\\Local\\ms-playwright';
  const expectedChrome = `${cacheDir}\\chromium-1255\\chrome-win64\\chrome.exe`;
  const resolved = resolveChromiumExecutable({
    headless: false,
    env: { LOCALAPPDATA: 'C:\\Users\\dev\\AppData\\Local' },
    platform: 'win32',
    getDefaultExecutablePath: () => expectedChrome,
    ...fakeFs({ files: [expectedChrome] }),
  });
  assert.equal(resolved, undefined);
});

test('falls back to newest cached Windows chromium binary when expected revision is missing', () => {
  const cacheDir = 'C:\\Users\\dev\\AppData\\Local\\ms-playwright';
  const chrome1187 = `${cacheDir}\\chromium-1187\\chrome-win\\chrome.exe`;
  const chrome1200 = `${cacheDir}\\chromium-1200\\chrome-win\\chrome.exe`;
  const chrome1243 = `${cacheDir}\\chromium-1243\\chrome-win64\\chrome.exe`;
  const shell1243 = `${cacheDir}\\chromium_headless_shell-1243\\chrome-headless-shell-win64\\chrome-headless-shell.exe`;

  const resolved = resolveChromiumExecutable({
    headless: true,
    env: { LOCALAPPDATA: 'C:\\Users\\dev\\AppData\\Local' },
    platform: 'win32',
    getDefaultExecutablePath: () => `${cacheDir}\\chromium-1255\\chrome-win64\\chrome.exe`,
    ...fakeFs({
      files: [chrome1187, chrome1200, chrome1243, shell1243],
      dirs: {
        [cacheDir]: [
          'chromium-1187',
          'chromium-1200',
          'chromium-1243',
          'chromium_headless_shell-1187',
          'chromium_headless_shell-1200',
          'chromium_headless_shell-1243',
          'ffmpeg-1011',
        ],
      },
    }),
  });
  assert.equal(resolved, chrome1243);
});

test('sorts cached revisions numerically rather than lexicographically', () => {
  const cacheDir = 'C:\\Users\\dev\\AppData\\Local\\ms-playwright';
  const chrome999 = `${cacheDir}\\chromium-999\\chrome-win64\\chrome.exe`;
  const chrome1000 = `${cacheDir}\\chromium-1000\\chrome-win64\\chrome.exe`;

  const resolved = resolveChromiumExecutable({
    headless: true,
    env: { LOCALAPPDATA: 'C:\\Users\\dev\\AppData\\Local' },
    platform: 'win32',
    getDefaultExecutablePath: () => `${cacheDir}\\chromium-1255\\chrome-win64\\chrome.exe`,
    ...fakeFs({
      files: [chrome999, chrome1000],
      dirs: { [cacheDir]: ['chromium-999', 'chromium-1000'] },
    }),
  });
  assert.equal(resolved, chrome1000);
});

test('uses cached headless shell for headless runs when full chromium is absent, but never for headed runs', () => {
  const cacheDir = 'C:\\Users\\dev\\AppData\\Local\\ms-playwright';
  const shell1243 = `${cacheDir}\\chromium_headless_shell-1243\\chrome-headless-shell-win64\\chrome-headless-shell.exe`;
  const fsMock = fakeFs({
    files: [shell1243],
    dirs: { [cacheDir]: ['chromium_headless_shell-1243'] },
  });

  const headlessResolved = resolveChromiumExecutable({
    headless: true,
    env: { LOCALAPPDATA: 'C:\\Users\\dev\\AppData\\Local' },
    platform: 'win32',
    getDefaultExecutablePath: () => `${cacheDir}\\chromium-1255\\chrome-win64\\chrome.exe`,
    ...fsMock,
  });
  assert.equal(headlessResolved, shell1243);

  const headedResolved = resolveChromiumExecutable({
    headless: false,
    env: { LOCALAPPDATA: 'C:\\Users\\dev\\AppData\\Local' },
    platform: 'win32',
    getDefaultExecutablePath: () => `${cacheDir}\\chromium-1255\\chrome-win64\\chrome.exe`,
    ...fsMock,
  });
  assert.equal(headedResolved, undefined);
});

test('prefers higher-revision headless shell when headless, and full chromium when headed', () => {
  const cacheDir = 'C:\\Users\\dev\\AppData\\Local\\ms-playwright';
  const chrome1243 = `${cacheDir}\\chromium-1243\\chrome-win64\\chrome.exe`;
  const shell1250 = `${cacheDir}\\chromium_headless_shell-1250\\chrome-headless-shell-win64\\chrome-headless-shell.exe`;
  const fsMock = fakeFs({
    files: [chrome1243, shell1250],
    dirs: { [cacheDir]: ['chromium-1243', 'chromium_headless_shell-1250'] },
  });

  assert.equal(
    resolveChromiumExecutable({
      headless: true,
      env: { LOCALAPPDATA: 'C:\\Users\\dev\\AppData\\Local' },
      platform: 'win32',
      getDefaultExecutablePath: () => `${cacheDir}\\chromium-1255\\chrome-win64\\chrome.exe`,
      ...fsMock,
    }),
    shell1250
  );

  assert.equal(
    resolveChromiumExecutable({
      headless: false,
      env: { LOCALAPPDATA: 'C:\\Users\\dev\\AppData\\Local' },
      platform: 'win32',
      getDefaultExecutablePath: () => `${cacheDir}\\chromium-1255\\chrome-win64\\chrome.exe`,
      ...fsMock,
    }),
    chrome1243
  );
});

test('probes PLAYWRIGHT_BROWSERS_PATH and Linux default cache cleanly', () => {
  const customCache = '/opt/pw-browsers';
  const linuxChrome = `${customCache}/chromium-1243/chrome-linux64/chrome`;

  const resolved = resolveChromiumExecutable({
    headless: true,
    env: { PLAYWRIGHT_BROWSERS_PATH: customCache },
    platform: 'linux',
    homedir: '/home/dev',
    getDefaultExecutablePath: () => '/home/dev/.cache/ms-playwright/chromium-1255/chrome-linux64/chrome',
    ...fakeFs({
      files: [linuxChrome],
      dirs: { [customCache]: ['chromium-1243'] },
    }),
  });
  assert.equal(resolved, linuxChrome);
});

test('returns undefined without throwing when cache directory is absent or empty', () => {
  const resolved = resolveChromiumExecutable({
    headless: true,
    env: { LOCALAPPDATA: 'C:\\Users\\dev\\AppData\\Local' },
    platform: 'win32',
    getDefaultExecutablePath: () => { throw new Error('unsupported'); },
    ...fakeFs(),
  });
  assert.equal(resolved, undefined);
});

test('launch passes resolved executablePath to chromium.launch and omits it when undefined', async () => {
  const launchCalls = [];
  const timeouts = [];
  const fakeChromium = {
    launch: async (opts) => {
      launchCalls.push(opts);
      return {
        newContext: async (ctxOpts) => ({
          ctxOpts,
          newPage: async () => ({
            setDefaultTimeout: (ms) => { timeouts.push(ms); },
          }),
        }),
      };
    },
  };

  await launch({
    headless: true,
    timeoutMs: 12345,
    extraArgs: ['--mute-audio'],
    _chromium: fakeChromium,
    _resolveExecutable: () => 'C:\\cached\\chrome.exe',
  });
  await launch({
    headless: false,
    _chromium: fakeChromium,
    _resolveExecutable: () => undefined,
  });

  assert.equal(launchCalls.length, 2);
  assert.equal(launchCalls[0].executablePath, 'C:\\cached\\chrome.exe');
  assert.equal(launchCalls[0].headless, true);
  assert.deepEqual(launchCalls[0].args, ['--no-sandbox', '--disable-dev-shm-usage', '--mute-audio']);
  assert.equal('executablePath' in launchCalls[1], false);
  assert.equal(launchCalls[1].headless, false);
  assert.deepEqual(timeouts, [12345, 30000]);
});
