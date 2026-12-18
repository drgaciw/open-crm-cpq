/**
 * Full UAT of Open CRM/CPQ — every page, field, card and workflow.
 *
 *   cd frontend
 *   npm run e2e:uat                          # everything (Jev suites need an API key in ../.env)
 *   npm run e2e:uat -- --suite organizations # one or more suites (comma separated)
 *   npm run e2e:uat -- --only organizations.crud   # only checks whose id starts with a prefix
 *   npm run e2e:uat -- --no-jev              # deterministic suites only; no API key needed
 *   npm run e2e:uat -- --strict              # known-defect tolerance off: expected FAILs count
 *   npm run e2e:uat -- --sweep               # delete UAT-* leftovers from older runs, then exit
 *   npm run e2e:uat -- --name leads          # evidence file stem (default uat-full)
 *   npm run e2e:uat -- --seed 20261218       # deterministic PRNG seed (or UAT_SEED env)
 *   npm run e2e:uat -- --walk-steps 12       # override step count for state-machine walks
 *   npm run e2e:uat -- --shuffle             # shuffle suite execution order via root PRNG
 *   npm run e2e:uat -- --no-random           # skip suites marked `random: true`
 *   npm run e2e:uat -- --allow-immutable     # opt-in to suites that create non-deletable records
 *
 * Suites and hypotheses are auto-discovered from uat/suites and uat/hypotheses, so adding one
 * never means editing this file.
 */
import { readdirSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { BASE, launch } from './lib/browser.mjs';
import { createReport, residueHint } from './lib/report.mjs';
import { purgeLocalResidue } from './lib/residue.mjs';
import { createApi } from './lib/api.mjs';
import { runPreflight, blockedReason } from './lib/preflight.mjs';
import { monitorPage } from './lib/health.mjs';
import { newRunId, ENTITY_TYPES, entityPath } from './uat/fixtures.mjs';
import { hashSeed, createRng } from './uat/lib/random.mjs';

const HERE = dirname(fileURLToPath(import.meta.url));

/**
 * Parse CLI flags and environment defaults for `uat-full.mjs`.
 * Exported so unit tests can verify option parsing without launching Playwright.
 *
 * @param {string[]} [argv]
 * @param {Record<string, string|undefined>} [env]
 * @param {() => number} [now]
 */
export function parseCliOptions(argv = process.argv.slice(2), env = process.env, now = () => Date.now()) {
  const flag = (name) => argv.includes(`--${name}`);
  const scalar = (name) => {
    const prefix = `--${name}=`;
    const inline = argv.find((arg) => arg.startsWith(prefix));
    if (inline !== undefined) return inline.slice(prefix.length) || null;
    const i = argv.indexOf(`--${name}`);
    return i >= 0 && argv[i + 1] !== undefined && !argv[i + 1].startsWith('--') ? argv[i + 1] : null;
  };
  const option = (name) => {
    const raw = scalar(name);
    return raw ? raw.split(',') : null;
  };

  const seedRaw = scalar('seed') ?? env.UAT_SEED ?? (now() >>> 0);
  const seed = hashSeed(seedRaw);

  const walkStepsRaw = scalar('walk-steps');
  let walkSteps;
  if (walkStepsRaw !== null) {
    if (!/^\d+$/.test(walkStepsRaw.trim())) {
      throw new Error(`invalid --walk-steps value '${walkStepsRaw}': expected a positive integer`);
    }
    const parsed = Number(walkStepsRaw.trim());
    if (!Number.isSafeInteger(parsed) || parsed <= 0) {
      throw new Error(`invalid --walk-steps value '${walkStepsRaw}': expected a positive integer`);
    }
    walkSteps = parsed;
  }

  return {
    onlySuites: option('suite'),
    onlyChecks: option('only'),
    useJev: !flag('no-jev'),
    strict: flag('strict'),
    isSweep: flag('sweep'),
    reportName: scalar('name') ?? 'uat-full',
    seed,
    walkSteps,
    useShuffle: flag('shuffle'),
    useRandom: !flag('no-random'),
    allowImmutable: flag('allow-immutable'),
  };
}

/**
 * Import every module in a folder. By convention a suite file is named after its suite id, so
 * `--suite` filters by file name *before* importing: a half-written suite elsewhere (several
 * authors work in this tree at once) can then never break an unrelated run. Whatever still
 * fails to import is reported per file instead of aborting the whole run.
 */
async function discover(folder, { names = null, onError } = {}) {
  const dir = resolve(HERE, 'uat', folder);
  const files = readdirSync(dir)
    .filter((f) => f.endsWith('.mjs') && !f.endsWith('.test.mjs'))
    .filter((f) => !names || names.includes(f.replace(/\.mjs$/, '')))
    .sort();
  const modules = [];
  for (const file of files) {
    try {
      const loaded = await import(pathToFileURL(resolve(dir, file)).href);
      modules.push(loaded.default);
    } catch (error) {
      onError?.(file, error);
    }
  }
  return modules;
}

/** Search every entity for leftovers of older runs and delete them. */
async function sweep(api, report) {
  for (const type of ENTITY_TYPES) {
    const base = entityPath(type);
    let removed = 0;
    try {
      const found = await api.get(`${base}/search?q=UAT-&page=0&size=200`).catch(() => api.get(`${base}?page=0&size=200`));
      const rows = Array.isArray(found) ? found : (found?.content ?? []);
      for (const row of rows) {
        const label = row.name ?? row.title ?? row.sku ?? row.lastName ?? row.externalId ?? '';
        if (!String(label).startsWith('UAT-')) continue;
        await api.del(`${base}/${row.id}`).then(() => removed++).catch((e) => report.residue({ type, id: row.id, reason: e.message }));
      }
      report.info(`sweep.${type}`, `removed ${removed}`);
    } catch (error) {
      report.info(`sweep.${type}`, `skipped: ${error.message}`, 'low');
    }
  }
}

async function main() {
  // A Playwright promise left pending when a check throws rejects once the browser closes. That
  // must never take the process down before the evidence is written.
  process.on('unhandledRejection', (reason) => {
    console.error(`(ignored unhandled rejection: ${String(reason?.message ?? reason).split(String.fromCharCode(10))[0]})`);
  });

  const {
    onlySuites,
    onlyChecks,
    useJev,
    strict,
    isSweep,
    reportName,
    seed,
    walkSteps,
    useShuffle,
    useRandom,
    allowImmutable,
  } = parseCliOptions();
  const rootRng = createRng(seed);
  // Separate evidence file per invocation, so concurrent runs do not overwrite each other.
  const runId = newRunId();

  const report = createReport(reportName, { strict, dir: resolve(HERE, '..', '.ci-tmp', 'uat-full') });
  const evidenceDir = resolve(HERE, '..', '.ci-tmp', 'uat-full', 'evidence');
  let browser;
  let preflight = {};
  let suiteOrder = [];

  try {
    // UTC + en-US pin date parsing and formatting; passed here so the older scripts are unaffected.
    const session = await launch({ contextOptions: { locale: 'en-US', timezoneId: 'UTC' } });
    browser = session.browser;
    const { page } = session;
    const api = createApi(page.request);
    const monitor = monitorPage(page);

    if (isSweep) {
      await sweep(api, report);
    } else {
      preflight = await runPreflight(page.request);
      for (const [key, result] of Object.entries(preflight)) {
        report.info(`preflight.${key}`, `${result.state}${result.status ? ` (HTTP ${result.status})` : ''} — gates: ${result.gates}`);
      }
      report.info(
        'uat.seed',
        `seed=${seed} shuffled=${useShuffle}${walkSteps !== undefined ? ` walkSteps=${walkSteps}` : ''}`,
      );

      const importFailed = (folder) => (file, error) =>
        report.fail(`discover.${folder}.${file}`, String(error?.message ?? error).split('\n')[0]);
      const hypotheses = (await discover('hypotheses', { onError: importFailed('hypotheses') })).flat();
      let suites = (await discover('suites', { names: onlySuites, onError: importFailed('suites') }))
        .filter((s) => !onlySuites || onlySuites.includes(s.id));
      if (onlySuites && !suites.length) throw new Error(`no suite matches --suite ${onlySuites.join(',')}`);
      if (useShuffle) {
        suites = rootRng.shuffle(suites);
      }
      suiteOrder = suites.map((s) => s.id);

      /** Lazily built so deterministic suites never need an API key. */
      let decider;
      const ctx = {
        page, api, monitor, report, preflight, runId, evidenceDir, launch,
        only: onlyChecks,
        useJev,
        seed,
        rng: rootRng,
        walkSteps,
        allowImmutable,
        async jev() {
          if (!useJev) return null;
          if (!decider) {
            const { createDecider } = await import('./lib/decide.mjs');
            decider = createDecider({ minConfidence: Number(process.env.UAT_MIN_CONFIDENCE) || 0.9 });
          }
          return decider;
        },
      };

      for (const suite of suites) {
        if (suite.jev && !useJev) {
          report.info(`${suite.id}`, 'skipped (--no-jev)');
          continue;
        }
        if (suite.random && !useRandom) {
          report.info(`${suite.id}`, 'skipped (--no-random)');
          continue;
        }
        const reason = suite.backend ? blockedReason(preflight, suite.backend) : null;
        if (reason) {
          report.blocked(suite.id, reason);
          continue;
        }
        console.log(`\n── suite: ${suite.id} ──`);
        try {
          await suite.run({ ...ctx, rng: rootRng.fork(suite.id) });
        } catch (error) {
          // A suite-level throw is a harness bug or an unrecoverable page; record and move on.
          report.fail(`${suite.id}.suite-crashed`, String(error?.message ?? error).split('\n')[0]);
        }
      }

      for (const item of await api.teardown()) report.residue(item);
      const leftover = residueHint(report.document().residue);
      if (leftover) report.info('teardown.residue', leftover, 'low');
      const purged = purgeLocalResidue({ base: BASE, residue: report.document().residue });
      if (purged) report.info('teardown.purge', purged, 'low');

      // GAP / unitOnly / falsePositive hypotheses have no browser check; list them so the report
      // accounts for every claim the static pass produced.
      for (const h of hypotheses) {
        if (h.triage === 'gap') report.gap(h.id, h.claim, { hypothesis: h.id });
        else if (h.triage === 'unitOnly') report.info(h.id, `unit-test only: ${h.claim}`);
        else if (h.triage === 'falsePositive') report.info(h.id, `false positive: ${h.claim}${h.note ? ` — ${h.note}` : ''}`);
      }
    }
  } catch (error) {
    report.fail('uat-full.fatal', String(error?.stack ?? error).split('\n').slice(0, 3).join(' | '));
  } finally {
    await browser?.close();
  }

  const failures = report.finish({
    runId,
    preflight,
    jev: useJev,
    suites: onlySuites ?? 'all',
    only: onlyChecks,
    seed,
    shuffled: useShuffle,
    suiteOrder,
  });
  process.exit(failures ? 1 : 0);
}

const isDirectRun = (() => {
  if (!process.argv[1]) return false;
  const entry = resolve(process.argv[1]);
  const self = fileURLToPath(import.meta.url);
  return process.platform === 'win32'
    ? entry.toLowerCase() === self.toLowerCase()
    : entry === self;
})();

if (isDirectRun) {
  await main();
}
