import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import { dirname, resolve, win32 as win32Path } from 'node:path';
import { fileURLToPath } from 'node:url';

/** scripts/dev/purge-uat-residue.sh at the repository root. */
export const PURGE_SCRIPT = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..', '..', 'scripts', 'dev', 'purge-uat-residue.sh');

const LOCAL_HOSTS = new Set(['localhost', '127.0.0.1', '[::1]']);
const WSL_BASH_SHIM_RE = /[\\/](system32|sysnative|windowsapps)[\\/]/i;

/**
 * Resolve how to execute a script via `execFileSync`.
 *
 * On POSIX, `.sh` files run directly via their shebang. On Windows, `execFileSync`
 * cannot execute `.sh` files directly (`EFTYPE`), and bare `bash` frequently hits
 * the WSL shim (`System32\bash.exe`) which mangles Windows paths. Prefer an
 * explicit `BASH_PATH`, then a non-WSL `bash.exe` on `PATH`, then standard Git
 * for Windows install locations.
 *
 * @param {string} cmd
 * @param {string[]} args
 * @param {object} [options]
 * @param {string} [options.platform]
 * @param {Record<string, string|undefined>} [options.env]
 * @param {(p: string) => boolean} [options.existsSync]
 * @returns {{file: string, args: string[]}}
 */
export function resolveScriptCommand(
  cmd,
  args = [],
  { platform = process.platform, env = process.env, existsSync = fs.existsSync } = {}
) {
  if (platform !== 'win32' || !/\.sh$/i.test(cmd)) {
    return { file: cmd, args };
  }

  const explicitBash = env.BASH_PATH?.trim();
  if (explicitBash) {
    return { file: explicitBash, args: [cmd, ...args] };
  }

  const candidates = [];
  const pathValue = env.PATH ?? env.Path ?? '';
  for (const dir of pathValue.split(';')) {
    const trimmed = dir.trim().replace(/^"|"$/g, '');
    if (!trimmed) continue;
    const candidate = win32Path.join(trimmed, 'bash.exe');
    if (!WSL_BASH_SHIM_RE.test(candidate)) candidates.push(candidate);
  }

  const programFiles = env.ProgramFiles?.trim();
  const programFilesX86 = env['ProgramFiles(x86)']?.trim();
  const localAppData = env.LOCALAPPDATA?.trim();
  for (const root of [programFiles, programFilesX86].filter(Boolean)) {
    candidates.push(win32Path.join(root, 'Git', 'bin', 'bash.exe'));
    candidates.push(win32Path.join(root, 'Git', 'usr', 'bin', 'bash.exe'));
  }
  if (localAppData) {
    candidates.push(win32Path.join(localAppData, 'Programs', 'Git', 'bin', 'bash.exe'));
    candidates.push(win32Path.join(localAppData, 'Programs', 'Git', 'usr', 'bin', 'bash.exe'));
  }

  const seen = new Set();
  for (const candidate of candidates) {
    const key = candidate.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    if (existsSync(candidate)) {
      return { file: candidate, args: [cmd, ...args] };
    }
  }

  return { file: 'bash', args: [cmd, ...args] };
}

/**
 * After teardown, soft-delete the accepted UAT quotes (and their contracts) that the API refuses to
 * delete, when the run used a local stack. Returns a one-line outcome for the report, or null when
 * nothing applied: a non-local base URL, no accepted-quote residue, or an isolated/keep-residue run.
 * Never throws.
 */
export function purgeLocalResidue({ base, residue, env = process.env, run = defaultRun }) {
  // An isolated deployment can use a different database from the default
  // local purge target. Its owner removes the dedicated database at teardown.
  if (env.UAT_KEEP_RESIDUE === '1' || env.UAT_ISOLATED_FIXTURES === '1') return null;
  let host;
  try { host = new URL(base).hostname; } catch { return null; }
  if (!LOCAL_HOSTS.has(host)) return null;
  const accepted = (residue ?? []).some((r) => r.type === 'quote' && /QUOTE_ACCEPTED_NO_DELETE|accepted quote/i.test(r.reason ?? ''));
  if (!accepted) return null;
  try {
    const out = run(PURGE_SCRIPT, ['--apply']);
    const done = String(out).split(/\r?\n/).filter((l) => l.startsWith('soft-deleted')).join(', ');
    return `purged locally: ${done || 'nothing to purge'}`;
  } catch (error) {
    return `local purge failed: ${String(error.message || error).split(/\r?\n/)[0]}`;
  }
}

function defaultRun(cmd, args) {
  const resolved = resolveScriptCommand(cmd, args);
  return execFileSync(resolved.file, resolved.args, { encoding: 'utf8', timeout: 30000 });
}
