/** Persist local demo records. Run from frontend with node e2e/seed-demo.mjs. */
import { existsSync, mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { parseArgs } from 'node:util';
import { request } from 'playwright';
import { createApi } from './lib/api.mjs';

async function runDemoSeed() {
  const { values: { dir, only } } = parseArgs({ options: {
    dir: { type: 'string', default: '.ci-tmp/demo' },
    only: { type: 'string' },
  } });
  const stages = {
    crm: async ctx => (await import('./demo/crm.mjs')).seedCrm(ctx),
    catalog: async ctx => (await import('./demo/catalog.mjs')).seedCatalog(ctx),
    quotes: async ctx => (await import('./demo/quotes.mjs')).seedQuotes(ctx),
  };
  if (only !== undefined && !Object.hasOwn(stages, only)) throw new Error('Expected --only crm|catalog|quotes');
  mkdirSync(dir, { recursive: true });
  const context = await request.newContext();
  const api = createApi(context, { base: 'http://localhost:4200' });
  const manifest = {};
  try {
    for (const [key, seed] of Object.entries(stages)) {
      const path = resolve(dir, key + '.json');
      manifest[key] = existsSync(path) ? JSON.parse(readFileSync(path, 'utf8'))[key] : {};
      if (only && only !== key) continue;
      const save = () => {
        writeFileSync(path + '.tmp', JSON.stringify({ [key]: manifest[key] }, null, 2));
        renameSync(path + '.tmp', path);
      };
      await seed({ api, manifest, save });
      save();
      console.log(key, Object.fromEntries(Object.entries(manifest[key])
        .filter(([, value]) => Array.isArray(value)).map(([name, rows]) => [name, rows.length])));
    }
  } finally {
    await context.dispose();
  }
}

await runDemoSeed();
