import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { mandatoryCompletion, required } from './mandatory.mjs';
import { resilience } from './workflows/resilience.mjs';

const authenticated = ['UAT-04', 'UAT-10', 'UAT-14'];

// These three require a verified session and are deliberately exercised twice.
// Never overwrite a failed observation, accept a duplicate or substitute an intercepted pass.
export function combine(dev, auth, faults = resilience.map(([id]) => id)) {
  const entries = [];
  for (const id of [...required, ...faults]) {
    const profile = authenticated.includes(id) ? 'auth' : 'contracts';
    const first = dev.filter(entry => entry.id === id);
    if (first.length !== 1 || (first[0].status !== 'PASS' &&
        !(profile === 'auth' && first[0].status === 'BLOCKED'))) throw Error('Incomplete dev workflow ' + id);
    const observations = profile === 'auth' ? auth : dev;
    if (mandatoryCompletion(observations, [id]).incomplete.length) throw Error('Incomplete ' + profile + ' workflow ' + id);
    const entry = observations.find(e => e.id === id);
    if (required.includes(id) && entry.evidence?.intercepted) throw Error('Intercepted workflow ' + id);
    entries.push({ id, status: entry.status, profile });
  }
  if (auth.length !== authenticated.length || dev.length !== entries.length) throw Error('Unexpected workflow result');
  return { ...mandatoryCompletion(entries), resilience: mandatoryCompletion(entries, faults), entries };
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const dir = process.env.UAT_ARTIFACT_DIR;
  const read = profile => JSON.parse(readFileSync(resolve(dir, profile, 'results.json'), 'utf8')).entries;
  const result = combine(read('contracts'), read('auth'));
  writeFileSync(resolve(dir, 'completion.json'), JSON.stringify(result, null, 2) + '\n');
  console.log('Mandatory workflows ' + result.passed + '/' + result.required +
    ', resilience ' + result.resilience.passed + '/' + result.resilience.required);
}
