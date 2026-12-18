import test from 'node:test';
import assert from 'node:assert/strict';
import { PURGE_SCRIPT, purgeLocalResidue, resolveScriptCommand } from './residue.mjs';

const accepted = { type: 'quote', id: 268, reason: 'DELETE /api/v1/quotes/268 -> HTTP 400: {"errorCode":"QUOTE_ACCEPTED_NO_DELETE"}' };

test('purges accepted-quote residue of a local run with the repo script', () => {
  const calls = [];
  const out = purgeLocalResidue({
    base: 'http://localhost:4200', residue: [accepted], env: {},
    run: (cmd, args) => { calls.push([cmd, ...args]); return 'BEGIN\nsoft-deleted 1\nsoft-deleted 1\nCOMMIT\n'; },
  });
  assert.equal(calls.length, 1);
  assert.match(calls[0][0], /scripts[\\/]dev[\\/]purge-uat-residue\.sh$/);
  assert.deepEqual(calls[0].slice(1), ['--apply']);
  assert.equal(out, 'purged locally: soft-deleted 1, soft-deleted 1');
});

test('does nothing for a non-local base URL, without accepted quotes, or when asked to keep residue', () => {
  const run = () => assert.fail('must not run');
  assert.equal(purgeLocalResidue({ base: 'https://staging.example.com', residue: [accepted], env: {}, run }), null);
  assert.equal(purgeLocalResidue({ base: 'http://localhost:4200', residue: [{ type: 'lead', id: 1, reason: 'CONVERTED' }], env: {}, run }), null);
  assert.equal(purgeLocalResidue({ base: 'http://localhost:4200', residue: [accepted], env: { UAT_KEEP_RESIDUE: '1' }, run }), null);
});

test('reports a failed purge instead of throwing', () => {
  const out = purgeLocalResidue({
    base: 'http://127.0.0.1:4200', residue: [accepted], env: {},
    run: () => { throw new Error('docker: not found'); },
  });
  assert.equal(out, 'local purge failed: docker: not found');
});

test('leaves accepted fixtures for teardown of an explicitly isolated stack', () => {
  const calls = [];
  const outcome = purgeLocalResidue({
    base: 'http://127.0.0.1:14200',
    residue: [accepted],
    env: { UAT_ISOLATED_FIXTURES: '1' },
    run: (...args) => { calls.push(args); },
  });
  assert.equal(outcome, null);
  assert.deepEqual(calls, []);
});

test('handles CRLF output from Windows bash without trailing carriage returns', () => {
  const out = purgeLocalResidue({
    base: 'http://localhost:4200',
    residue: [accepted],
    env: {},
    run: () => 'BEGIN\r\nsoft-deleted 1\r\nsoft-deleted 2\r\nCOMMIT\r\n',
  });
  assert.equal(out, 'purged locally: soft-deleted 1, soft-deleted 2');
});

test('resolveScriptCommand runs .sh directly on POSIX and non-.sh directly on Windows', () => {
  assert.deepEqual(
    resolveScriptCommand('/repo/scripts/dev/purge-uat-residue.sh', ['--apply'], { platform: 'linux', env: {} }),
    { file: '/repo/scripts/dev/purge-uat-residue.sh', args: ['--apply'] }
  );
  assert.deepEqual(
    resolveScriptCommand('docker', ['ps'], { platform: 'win32', env: {} }),
    { file: 'docker', args: ['ps'] }
  );
});

test('resolveScriptCommand wraps .sh scripts with non-WSL bash on Windows, skipping System32 and WindowsApps shims', () => {
  const script = 'C:\\repo\\scripts\\dev\\purge-uat-residue.sh';
  const existing = new Set([
    'C:\\Windows\\System32\\bash.exe',
    'C:\\Users\\dev\\AppData\\Local\\Microsoft\\WindowsApps\\bash.exe',
    'C:\\Program Files\\Git\\usr\\bin\\bash.exe',
  ]);
  const resolved = resolveScriptCommand(script, ['--apply'], {
    platform: 'win32',
    env: {
      PATH: 'C:\\Windows\\System32;C:\\Users\\dev\\AppData\\Local\\Microsoft\\WindowsApps;C:\\Program Files\\Git\\usr\\bin',
    },
    existsSync: (p) => existing.has(p),
  });
  assert.deepEqual(resolved, {
    file: 'C:\\Program Files\\Git\\usr\\bin\\bash.exe',
    args: [script, '--apply'],
  });
});

test('resolveScriptCommand falls back to Git for Windows standard install paths when PATH has only WSL bash', () => {
  const script = 'C:\\repo\\scripts\\dev\\purge-uat-residue.sh';
  const gitBash = 'C:\\Program Files\\Git\\bin\\bash.exe';
  const existing = new Set(['C:\\Windows\\System32\\bash.exe', gitBash]);
  const resolved = resolveScriptCommand(script, ['--apply'], {
    platform: 'win32',
    env: {
      Path: 'C:\\Windows\\System32',
      ProgramFiles: 'C:\\Program Files',
    },
    existsSync: (p) => existing.has(p),
  });
  assert.deepEqual(resolved, {
    file: gitBash,
    args: [script, '--apply'],
  });
});

test('resolveScriptCommand respects explicit BASH_PATH on Windows and falls back to bare bash if none exist', () => {
  const script = 'C:\\repo\\scripts\\dev\\purge-uat-residue.sh';
  assert.deepEqual(
    resolveScriptCommand(script, ['--apply'], {
      platform: 'win32',
      env: { BASH_PATH: '  D:\\tools\\git\\bin\\bash.exe  ' },
      existsSync: () => false,
    }),
    { file: 'D:\\tools\\git\\bin\\bash.exe', args: [script, '--apply'] }
  );
  assert.deepEqual(
    resolveScriptCommand(script, ['--apply'], {
      platform: 'win32',
      env: {},
      existsSync: () => false,
    }),
    { file: 'bash', args: [script, '--apply'] }
  );
});

test('resolveScriptCommand resolves a runnable bash wrapper for PURGE_SCRIPT on Windows host', { skip: process.platform !== 'win32' }, () => {
  const resolved = resolveScriptCommand(PURGE_SCRIPT, ['--dry-run']);
  assert.notEqual(resolved.file, PURGE_SCRIPT);
  assert.match(resolved.file, /bash(\.exe)?$/i);
  assert.doesNotMatch(resolved.file, /[\\/](system32|sysnative|windowsapps)[\\/]/i);
  assert.deepEqual(resolved.args, [PURGE_SCRIPT, '--dry-run']);
});
